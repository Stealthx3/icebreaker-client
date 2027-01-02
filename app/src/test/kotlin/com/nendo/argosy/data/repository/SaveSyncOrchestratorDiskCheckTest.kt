package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.sync.SaveClaim
import com.nendo.argosy.data.sync.SaveLookup
import com.nendo.argosy.data.sync.SaveOwnershipTracker
import com.nendo.argosy.data.sync.SavePathResolver
import com.nendo.argosy.data.sync.SyncQueueManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.Instant

class SaveSyncOrchestratorDiskCheckTest {
    private val gameId = 1L
    private val emulatorId = "retroarch"
    private val savePath = "/saves/game.srm"
    private val owner = 3L

    private val saveSyncDao: SaveSyncDao = mockk(relaxed = true)
    private val saveCacheDao: SaveCacheDao = mockk(relaxed = true)
    private val saveCacheManager: SaveCacheManager = mockk(relaxed = true)
    private val activeSaveRepository: ActiveSaveRepository = mockk(relaxed = true)
    private val gameDao: GameDao = mockk(relaxed = true)
    private val savePathResolver: SavePathResolver = mockk(relaxed = true)
    private val apiClient: SaveSyncApiClient = mockk(relaxed = true)
    private val ownership: SaveOwnershipTracker = mockk(relaxed = true)

    private val queueDao: com.nendo.argosy.data.local.dao.PendingSyncQueueDao = mockk(relaxed = true)
    private val payloads = com.nendo.argosy.data.sync.SyncPayloadCodec(com.squareup.moshi.Moshi.Builder().build())

    private val orchestrator = SaveSyncOrchestrator(
        saveSyncDao = saveSyncDao,
        saveCacheDao = saveCacheDao,
        saveCacheManager = { saveCacheManager },
        activeSaveRepository = activeSaveRepository,
        serverSaveGate = ServerSaveGate(activeSaveRepository, saveSyncDao, mockk(relaxed = true)),
        pendingSyncQueueDao = queueDao,
        gameDao = gameDao,
        emulatorResolver = mockk(relaxed = true),
        savePathResolver = savePathResolver,
        userPreferencesRepository = mockk(relaxed = true),
        syncPreferencesRepository = mockk(relaxed = true),
        syncQueueManager = SyncQueueManager(),
        apiClient = { apiClient },
        payloadCodec = payloads,
        saveHandlerRegistry = mockk(relaxed = true),
        saveAccessNotices = com.nendo.argosy.data.sync.SaveAccessNotices(),
        saveOwnershipTracker = ownership,
        accountSwitchMarkerStore = mockk(relaxed = true),
        fileAccessLayer = mockk(relaxed = true),
        gameArtDao = mockk(relaxed = true),
        diskJudge = ActiveSaveDiskJudge(saveCacheDao, saveSyncDao, ownership)
    )

    private val active = SaveCacheEntity(
        id = 50L,
        gameId = gameId,
        emulatorId = emulatorId,
        cachedAt = Instant.parse("2026-10-01T00:00:00Z"),
        saveSize = 10,
        cachePath = "x/game.srm",
        contentHash = "server-form",
        identityHash = "server-form",
        channelName = "autosave",
        rommSaveId = 9L
    )

    @Before
    fun setup() {
        coEvery { gameDao.getById(gameId) } returns GameEntity(
            id = gameId,
            platformId = 1L,
            title = "Game",
            sortTitle = "game",
            localPath = "/roms/game.sfc",
            rommId = 100L,
            igdbId = null,
            source = GameSource.ROMM_SYNCED,
            platformSlug = "snes"
        )
        coEvery { activeSaveRepository.getActiveRow(gameId) } returns active
        coEvery { saveCacheDao.getMostRecent(gameId, owner) } returns active
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Found(savePath)
        coEvery { saveCacheManager.calculateLocalSaveHash(savePath, gameId, emulatorId) } returns "disk"
        coEvery { saveCacheManager.cacheAsRollback(any(), any(), any()) } returns SaveCacheManager.CacheResult.Created(0L, ROLLBACK_ID)
        coEvery { saveCacheManager.restoreSave(any(), any(), any()) } returns true
        coEvery { saveCacheManager.isRestorable(any()) } returns true
        coEvery { apiClient.clearSavesBeforeRestore(any(), any(), any(), any()) } returns true
        coEvery { saveCacheDao.getAllByGameChannelAndHash(any(), any(), any(), any()) } returns emptyList()
        coEvery { ownership.claim(any(), any()) } returns SaveClaim.Unowned
    }

    private suspend fun check(secureSaves: Boolean) =
        orchestrator.checkDiskAgainstActive(gameId, emulatorId, null, secureSaves, owner)

    @Test
    fun `Secure Saves on restores the active version over a differing disk, after protecting the disk`() = runTest {
        assertEquals(SaveSyncOrchestrator.DiskCheck.Restored, check(secureSaves = true))
        coVerifyOrder {
            saveCacheManager.cacheAsRollback(gameId, emulatorId, savePath)
            apiClient.clearSavesBeforeRestore(savePath, "snes", any(), any())
            saveCacheManager.restoreSave(active.id, savePath, emulatorId)
        }
    }

    @Test
    fun `Secure Saves on never overwrites a disk it could not protect`() = runTest {
        coEvery { saveCacheManager.cacheAsRollback(any(), any(), any()) } returns SaveCacheManager.CacheResult.Failed

        assertEquals(SaveSyncOrchestrator.DiskCheck.Failed, check(secureSaves = true))
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
        coVerify(exactly = 0) { apiClient.clearSavesBeforeRestore(any(), any(), any(), any()) }
    }

    @Test
    fun `a restore that fails after the clear puts the disk save back from its backup`() = runTest {
        coEvery { saveCacheManager.restoreSave(active.id, savePath, emulatorId) } returns false

        assertEquals(SaveSyncOrchestrator.DiskCheck.Failed, check(secureSaves = true))
        coVerify { saveCacheManager.restoreSave(ROLLBACK_ID, savePath, emulatorId) }
    }

    @Test
    fun `a failed clear puts the disk save back from its backup`() = runTest {
        coEvery { apiClient.clearSavesBeforeRestore(any(), any(), any(), any()) } returns false

        assertEquals(SaveSyncOrchestrator.DiskCheck.Failed, check(secureSaves = true))
        coVerify(exactly = 0) { saveCacheManager.restoreSave(active.id, any(), any()) }
        coVerify { saveCacheManager.restoreSave(ROLLBACK_ID, savePath, emulatorId) }
    }

    @Test
    fun `a save found on disk is filed under the slot the game is on`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(gameId) } returns active.copy(channelName = "Second")
        assertEquals(SaveSyncOrchestrator.DiskCheck.Adopted, orchestrator.checkDiskAgainstActive(gameId, emulatorId, "Second", false, owner))

        coEvery { activeSaveRepository.getActiveRow(gameId) } returns null
        listOf(true, false).forEach { secureSaves ->
            assertEquals(SaveSyncOrchestrator.DiskCheck.Adopted, orchestrator.checkDiskAgainstActive(gameId, emulatorId, "Second", secureSaves, owner))
        }

        coVerify(exactly = 3) {
            saveCacheManager.cacheCurrentSave(gameId, emulatorId, savePath, "Second", any(), any(), any(), any(), any(), true, any(), any())
        }
        coVerify(exactly = 3) {
            saveCacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `Secure Saves off adopts a differing disk as a new dirty version`() = runTest {
        assertEquals(SaveSyncOrchestrator.DiskCheck.Adopted, check(secureSaves = false))
        coVerify {
            saveCacheManager.cacheCurrentSave(gameId, emulatorId, savePath, null, any(), any(), any(), any(), any(), true, any(), any())
        }
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
    }

    private fun givenRow(path: String, status: String) {
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "autosave", owner) } returns SaveSyncEntity(
            id = 4L, gameId = gameId, rommId = 100L, emulatorId = emulatorId, channelName = "autosave",
            rommSaveId = 9L, localSavePath = path, syncStatus = status
        )
    }

    @Test
    fun `a save that never reached the server is left for the player to decide`() = runTest {
        orchestrator.asksBeforeReplacing = true
        givenRow("/old/folder/game.srm", SaveSyncEntity.STATUS_SYNCED)

        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(savePath, unsentOnDisk = true), check(secureSaves = true))
        coVerify { saveSyncDao.upsert(match { it.localSavePath == savePath && it.syncStatus == SaveSyncEntity.STATUS_CONFLICT }) }
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
        coVerify(exactly = 0) { saveCacheManager.cacheAsRollback(any(), any(), any()) }
    }

    @Test
    fun `an older save the server also holds still gives way`() = runTest {
        orchestrator.asksBeforeReplacing = true
        givenRow(savePath, SaveSyncEntity.STATUS_SYNCED)
        coEvery { saveCacheDao.getAllByGameAndHash(gameId, owner, "disk") } returns listOf(active.copy(id = 49L, rommSaveId = 8L))

        assertEquals(SaveSyncOrchestrator.DiskCheck.Restored, check(secureSaves = true))
    }

    @Test
    fun `an open conflict keeps the disk untouched until it is answered`() = runTest {
        orchestrator.asksBeforeReplacing = true
        givenRow(savePath, SaveSyncEntity.STATUS_CONFLICT)

        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(savePath), check(secureSaves = true))
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
    }

    @Test
    fun `a disk holding the local form of the last transferred version matches`() = runTest {
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "autosave", owner) } returns SaveSyncEntity(
            id = 4L, gameId = gameId, rommId = 100L, emulatorId = emulatorId, channelName = "autosave",
            rommSaveId = 9L, localContentHash = "disk", syncStatus = SaveSyncEntity.STATUS_SYNCED
        )

        assertEquals(SaveSyncOrchestrator.DiskCheck.Matches, check(secureSaves = true))
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
        coVerify(exactly = 0) { saveCacheManager.cacheAsRollback(any(), any(), any()) }
    }

    @Test
    fun `a disk matching a newer unsynced version is progress and becomes active`() = runTest {
        val unsynced = active.copy(id = 61L, cachedAt = Instant.parse("2026-10-02T00:00:00Z"), contentHash = "disk", needsRemoteSync = true)
        coEvery { saveCacheDao.getAllByGameChannelAndHash(gameId, owner, "autosave", "disk") } returns listOf(unsynced)

        assertEquals(SaveSyncOrchestrator.DiskCheck.Adopted, check(secureSaves = true))
        coVerify { activeSaveRepository.activateCache(gameId, 61L) }
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
    }

    @Test
    fun `no save on disk for this emulator places the active version at the constructed save file`() = runTest {
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Absent
        val constructed = "/storage/emulated/0/RetroArch/saves/mGBA/game.srm"
        coEvery { savePathResolver.constructSavePath(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns constructed

        assertEquals(SaveSyncOrchestrator.DiskCheck.Restored, check(secureSaves = false))
        coVerify(exactly = 1) { saveCacheManager.restoreSave(active.id, constructed, emulatorId) }
        coVerify(exactly = 0) { saveCacheManager.restoreSave(active.id, match { "{" in it }, any()) }
    }

    @Test
    fun `an active version from another emulator is left to the cross-emulator migrator`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(gameId) } returns active.copy(emulatorId = "duckstation")
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Absent
        coEvery { savePathResolver.constructSavePath(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            "/storage/emulated/0/RetroArch/saves/game.srm"

        assertEquals(SaveSyncOrchestrator.DiskCheck.Untouched, check(secureSaves = false))
        assertEquals(SaveSyncOrchestrator.DiskCheck.Untouched, check(secureSaves = true))
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
        coVerify(exactly = 0) { saveCacheManager.cacheAsRollback(any(), any(), any()) }
    }

    @Test
    fun `an active version from another emulator never overwrites or adopts a differing disk`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(gameId) } returns active.copy(emulatorId = "duckstation")

        assertEquals(SaveSyncOrchestrator.DiskCheck.Untouched, check(secureSaves = true))
        assertEquals(SaveSyncOrchestrator.DiskCheck.Untouched, check(secureSaves = false))
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
        coVerify(exactly = 0) {
            saveCacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `a hardcore active version is left to the hardcore gate`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(gameId) } returns active.copy(isHardcore = true)

        assertEquals(SaveSyncOrchestrator.DiskCheck.Untouched, check(secureSaves = true))
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
    }

    private suspend fun placeFromOtherEmulator(secureSaves: Boolean, expectedExtension: String? = null) =
        orchestrator.reconcileDisk(
            gameDao.getById(gameId)!!, emulatorId, "autosave", active.copy(emulatorId = "snes9x_standalone"),
            secureSaves, owner, expectedExtension
        )

    @Test
    fun `a save from an unrouted emulator is placed into an empty target`() = runTest {
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Absent
        val constructed = "/storage/emulated/0/RetroArch/saves/Snes9x/game.srm"
        coEvery { savePathResolver.constructSavePath(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns constructed

        assertEquals(SaveSyncOrchestrator.DiskCheck.Restored, placeFromOtherEmulator(secureSaves = true))
        assertEquals(SaveSyncOrchestrator.DiskCheck.Restored, placeFromOtherEmulator(secureSaves = false))
        coVerify(exactly = 2) { saveCacheManager.restoreSave(active.id, constructed, emulatorId) }
    }

    @Test
    fun `Secure Saves on backs up a differing target and overwrites it with a save from an unrouted emulator`() = runTest {
        assertEquals(SaveSyncOrchestrator.DiskCheck.Restored, placeFromOtherEmulator(secureSaves = true))
        coVerifyOrder {
            saveCacheManager.cacheAsRollback(gameId, emulatorId, savePath)
            saveCacheManager.restoreSave(active.id, savePath, emulatorId)
        }
    }

    @Test
    fun `Secure Saves off adopts a differing target instead of overwriting it with a save from an unrouted emulator`() = runTest {
        assertEquals(SaveSyncOrchestrator.DiskCheck.Adopted, placeFromOtherEmulator(secureSaves = false))
        coVerify {
            saveCacheManager.cacheCurrentSave(gameId, emulatorId, savePath, "autosave", any(), any(), any(), any(), any(), true, any(), any())
        }
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
    }

    @Test
    fun `a save path of another shape than the cached file is never written`() = runTest {
        assertEquals(SaveSyncOrchestrator.DiskCheck.Failed, placeFromOtherEmulator(secureSaves = true, expectedExtension = "sav"))
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Absent
        coEvery { savePathResolver.constructSavePath(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns "/saves/game.srm"
        assertEquals(SaveSyncOrchestrator.DiskCheck.Failed, placeFromOtherEmulator(secureSaves = false, expectedExtension = "sav"))

        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
        coVerify(exactly = 0) { saveCacheManager.cacheAsRollback(any(), any(), any()) }
    }

    @Test
    fun `a save path of the cached file's shape is written`() = runTest {
        assertEquals(SaveSyncOrchestrator.DiskCheck.Restored, placeFromOtherEmulator(secureSaves = true, expectedExtension = "srm"))
        coVerify(exactly = 1) { saveCacheManager.restoreSave(active.id, savePath, emulatorId) }
    }

    private companion object {
        const val ROLLBACK_ID = 99L
    }

    /**
     * PC Engine and MAME under 1.0.1: the good save is in one core's folder, the game's blank one in
     * another's.
     */
    private fun goodSaveInAnotherFolder(diskHash: String = "disk"): String {
        val old = java.io.File.createTempFile("game", ".srm").apply { deleteOnExit() }
        coEvery { saveCacheManager.calculateLocalSaveHash(old.path, gameId, emulatorId) } returns "server-form"
        coEvery { saveCacheManager.calculateLocalSaveHash(savePath, gameId, emulatorId) } returns diskHash
        coEvery { saveCacheDao.getActive(gameId, owner) } returns active
        givenRow(old.path, SaveSyncEntity.STATUS_SYNCED)
        orchestrator.asksBeforeReplacing = true
        return old.path
    }

    @Test
    fun `a blank save beside a good one in another core's folder asks under either Secure Saves setting`() = runTest {
        goodSaveInAnotherFolder()
        coEvery { saveCacheDao.getAllByGameAndHash(gameId, owner, "disk") } returns listOf(active.copy(id = 49L, rommSaveId = 8L))

        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(savePath), check(secureSaves = false))
        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(savePath), check(secureSaves = true))
        coVerify(exactly = 2) {
            saveSyncDao.upsert(match { it.localSavePath == savePath && it.rommSaveId == 9L && it.syncStatus == SaveSyncEntity.STATUS_CONFLICT })
        }
        coVerify(exactly = 0) {
            saveCacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `the active version already in the new core's folder only updates the known path`() = runTest {
        goodSaveInAnotherFolder(diskHash = "server-form")

        assertEquals(SaveSyncOrchestrator.DiskCheck.Matches, check(secureSaves = true))
        coVerify(exactly = 1) { saveSyncDao.updateLocalSavePath(4L, savePath) }
        coVerify(exactly = 0) { saveSyncDao.upsert(any()) }
    }

    @Test
    fun `where nobody can be asked an unsent save is backed up and replaced`() = runTest {
        orchestrator.asksBeforeReplacing = true

        val check = orchestrator.reconcileDisk(
            gameDao.getById(gameId)!!, emulatorId, "autosave", active.copy(emulatorId = "snes9x_standalone"), true, owner, null, mayAsk = false
        )

        assertEquals(SaveSyncOrchestrator.DiskCheck.Restored, check)
        coVerify(exactly = 1) { saveCacheManager.cacheAsRollback(gameId, emulatorId, savePath) }
    }

    @Test
    fun `an open choice offers the save the game wrote, not the one left in the core's folder`() = runTest {
        orchestrator.asksBeforeReplacing = true
        val written = java.io.File.createTempFile("game", ".srm").apply { deleteOnExit() }
        givenRow(written.path, SaveSyncEntity.STATUS_CONFLICT)

        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(written.path), check(secureSaves = true))
        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(written.path), check(secureSaves = false))
    }

    @Test
    fun `a card whose placing was cut off is neither adopted nor replaced under either Secure Saves setting`() = runTest {
        orchestrator.asksBeforeReplacing = true
        io.mockk.every { savePathResolver.wasPlacingCutOff(savePath) } returns true
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "autosave", owner) } returns null

        for (secureSaves in listOf(true, false)) {
            assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(savePath, unsentOnDisk = true), check(secureSaves))
        }

        coVerifyOrder {
            saveSyncDao.upsert(match { it.gameId == gameId && it.localSavePath == savePath && it.syncStatus == SaveSyncEntity.STATUS_CONFLICT })
            savePathResolver.forgetCutOff(savePath)
        }
        coVerify(exactly = 0) { saveCacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
    }

    @Test
    fun `placing over a card whose known file is gone keeps the other files first`() = runTest {
        val game = gameDao.getById(gameId)!!
        coEvery { saveCacheManager.protectCard(game, emulatorId, "/gone/a.gci") } returns false
        assertEquals(false, orchestrator.placeVersion(game, emulatorId, active, "/gone/a.gci"))
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }

        coEvery { saveCacheManager.protectCard(game, emulatorId, "/gone/a.gci") } returns true
        assertEquals(true, orchestrator.placeVersion(game, emulatorId, active, "/gone/a.gci"))
    }

    @Test
    fun `a marker left on a complete card costs one question`() = runTest {
        orchestrator.asksBeforeReplacing = true
        var marked = true
        var row = SaveSyncEntity(
            id = 4L, gameId = gameId, rommId = 100L, emulatorId = emulatorId, channelName = "autosave",
            rommSaveId = 9L, localSavePath = savePath, localContentHash = "disk", syncStatus = SaveSyncEntity.STATUS_SYNCED
        )
        io.mockk.every { savePathResolver.wasPlacingCutOff(savePath) } answers { marked }
        io.mockk.every { savePathResolver.forgetCutOff(savePath) } answers { marked = false }
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "autosave", owner) } answers { row }
        coEvery { saveSyncDao.upsert(any()) } answers { row = firstArg(); 4L }

        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(savePath, unsentOnDisk = true), check(secureSaves = true))
        assertEquals(SaveSyncEntity.STATUS_CONFLICT, row.syncStatus)

        row = row.copy(syncStatus = SaveSyncEntity.STATUS_SYNCED)
        repeat(2) { assertEquals(SaveSyncOrchestrator.DiskCheck.Matches, check(secureSaves = true)) }
        coVerify(exactly = 1) { saveSyncDao.upsert(any()) }
        coVerify(exactly = 0) { saveCacheManager.restoreSave(any(), any(), any()) }
    }

    @Test
    fun `a marker on another card folder of the game is asked about and removed too`() = runTest {
        orchestrator.asksBeforeReplacing = true
        coEvery { savePathResolver.gciFilesOf(any(), emulatorId) } returns listOf(savePath, "/Card B/a.gci")
        io.mockk.every { savePathResolver.wasPlacingCutOff("/Card B/a.gci") } returns true

        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(savePath, unsentOnDisk = true), check(secureSaves = false))
        io.mockk.verify(exactly = 1) { savePathResolver.forgetCutOff("/Card B/a.gci") }
    }

    private fun scansOneGame() {
        coEvery { gameDao.getDownloadedRommGameIds() } returns listOf(gameId)
        coEvery { gameDao.getByIds(any()) } coAnswers { listOf(gameDao.getById(gameId)!!) }
        coEvery { apiClient.resolveEmulatorForGame(any()) } returns emulatorId
        coEvery { activeSaveRepository.getActiveChannel(gameId) } returns "autosave"
        val file = java.io.File.createTempFile("scan", ".gci").apply { deleteOnExit() }
        coEvery { savePathResolver.discoverSavePath(any(), any(), any(), any(), any(), any(), any(), any()) } returns file.path
        coEvery { savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any()) } returns SaveLookup.Found(file.path)
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns null
        coEvery { saveCacheDao.getMostRecentInChannel(any(), any(), any()) } returns null
        coEvery {
            saveCacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveCacheManager.CacheResult.Created(0L, 61L)
    }

    @Test
    fun `neither scan picks up a card that waits for the player`() = runTest {
        scansOneGame()
        coEvery { savePathResolver.holdsBackSync(any(), emulatorId) } returns true

        for (secureSaves in listOf(true, false)) assertEquals(0, orchestrator.scanAndQueueLocalChanges(secureSaves))
        assertEquals(SaveSyncOrchestrator.RefreshOutcome.Unchanged, orchestrator.refreshCacheFromSystem(gameId, emulatorId, "autosave", owner))

        coVerify(exactly = 0) { queueDao.insert(any()) }
        coVerify(exactly = 0) { saveCacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }

        coEvery { savePathResolver.holdsBackSync(any(), emulatorId) } returns false
        for (secureSaves in listOf(true, false)) assertEquals(1, orchestrator.scanAndQueueLocalChanges(secureSaves))
    }

    private fun queued(id: Long, channel: String?, cacheId: Long?, type: com.nendo.argosy.data.local.entity.SyncType = com.nendo.argosy.data.local.entity.SyncType.SAVE_FILE) =
        com.nendo.argosy.data.local.entity.PendingSyncQueueEntity(
            id = id, gameId = gameId, rommId = 100L, syncType = type, priority = 0, ownerUserId = owner, cacheId = cacheId,
            payloadJson = payloads.encode(com.nendo.argosy.data.sync.SaveFilePayload(emulatorId, channel))
        )

    @Test
    fun `the server's save drops the waiting uploads of that slot and keeps their versions`() = runTest {
        val versions = (61L..63L).map { active.copy(id = it) }
        versions.forEach { version -> coEvery { saveCacheDao.getById(version.id) } returns version }
        coEvery { saveCacheManager.isRestorable(versions[2]) } returns false
        coEvery { saveCacheManager.getCacheFile(versions[2]) } returns java.io.File("/gone")
        coEvery { queueDao.getByGameIdForOwner(gameId, any()) } returns listOf(
            queued(1L, "autosave", 61L), queued(2L, "Before boss", 62L), queued(3L, "autosave", 63L), queued(4L, null, null),
            queued(5L, "autosave", 61L, com.nendo.argosy.data.local.entity.SyncType.SAVE_STATE)
        )

        orchestrator.dropSupersededUploads(gameId, "autosave")

        coVerify(exactly = 1) { queueDao.deleteById(1L) }
        coVerify(exactly = 1) { queueDao.deleteById(4L) }
        coVerify(exactly = 1) { queueDao.deleteById(3L) }
        coVerify(exactly = 3) { queueDao.deleteById(any()) }
        coVerify(exactly = 1) { saveCacheDao.setLocked(61L, true) }
        coVerify(exactly = 1) { saveCacheDao.setLocked(63L, true) }
        coVerify(exactly = 2) { saveCacheDao.setLocked(any(), any()) }
    }

    @Test
    fun `a restored version keeps its own waiting upload, and none reads the disk for another slot`() = runTest {
        coEvery { queueDao.getByGameIdForOwner(gameId, any()) } returns listOf(
            queued(1L, "Before boss", 61L), queued(2L, "Before boss", 62L), queued(3L, "autosave", 63L), queued(4L, null, null)
        )

        orchestrator.dropSupersededUploads(gameId, "Before boss", restoredCacheId = 62L)

        coVerify(exactly = 1) { queueDao.deleteById(1L) }
        coVerify(exactly = 1) { queueDao.deleteById(4L) }
        coVerify(exactly = 2) { queueDao.deleteById(any()) }
        coVerify(exactly = 0) { saveCacheDao.setLocked(62L, any()) }
    }

    @Test
    fun `a save on RomM is no newer than the disk only when its version came first`() = runTest {
        val onRomM = com.nendo.argosy.data.remote.romm.RomMSave(id = 70L, romId = 100L, userId = 1L, fileName = "game.srm", updatedAt = "2026-10-05T00:00:00Z")
        coEvery { saveCacheDao.getAllByGameAndHash(gameId, any(), "disk") } returns listOf(active.copy(id = 52L))
        for ((sent, expected) in listOf(51L to true, 52L to true, 53L to false)) {
            coEvery { saveCacheDao.getAllByServerSave(gameId, any(), 70L) } returns listOf(active.copy(id = sent))
            assertEquals(expected, orchestrator.isNoNewerThan(onRomM, gameId, emulatorId, savePath))
        }
        coEvery { saveCacheDao.getAllByServerSave(gameId, any(), 70L) } returns emptyList()
        assertEquals(false, orchestrator.isNoNewerThan(onRomM, gameId, emulatorId, savePath))
    }
}
