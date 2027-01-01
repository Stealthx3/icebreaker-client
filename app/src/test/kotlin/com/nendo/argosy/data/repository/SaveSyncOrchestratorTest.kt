package com.nendo.argosy.data.repository

import com.nendo.argosy.data.emulator.EmulatorResolver
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.PendingSyncQueueDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.PendingSyncQueueEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.local.entity.SyncType
import com.nendo.argosy.data.local.entity.SyncPriority
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.preferences.UserPreferences
import com.nendo.argosy.data.preferences.UserPreferencesRepository
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.sync.SaveClaim
import com.nendo.argosy.data.sync.SaveLookup
import com.nendo.argosy.data.sync.SaveOwnershipTracker
import com.nendo.argosy.data.sync.SavePathResolver
import com.nendo.argosy.data.sync.SyncQueueManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SaveSyncOrchestratorTest {

    private lateinit var saveSyncDao: SaveSyncDao
    private lateinit var pendingSyncQueueDao: PendingSyncQueueDao
    private lateinit var gameDao: GameDao
    private lateinit var emulatorResolver: EmulatorResolver
    private lateinit var savePathResolver: SavePathResolver
    private lateinit var userPreferencesRepository: UserPreferencesRepository
    private lateinit var syncPreferencesRepository: SyncPreferencesRepository
    private lateinit var syncQueueManager: SyncQueueManager
    private lateinit var mockApiClient: SaveSyncApiClient
    private lateinit var apiClient: dagger.Lazy<SaveSyncApiClient>
    private lateinit var saveCacheDao: SaveCacheDao
    private lateinit var saveCacheManager: SaveCacheManager
    private lateinit var saveOwnershipTracker: SaveOwnershipTracker
    private lateinit var activeSaveRepository: ActiveSaveRepository
    private lateinit var orchestrator: SaveSyncOrchestrator
    private val fileAccessLayer = mockk<com.nendo.argosy.data.storage.FileAccessLayer>(relaxed = true)

    private val testGame = GameEntity(
        id = 1L,
        title = "Pokemon Violet",
        sortTitle = "pokemon violet",
        platformId = 2L,
        platformSlug = "switch",
        rommId = 200L,
        igdbId = null,
        localPath = "/storage/roms/switch/Pokemon Violet.nsp",
        source = GameSource.ROMM_SYNCED
    )

    private val switchMarkers: com.nendo.argosy.data.preferences.AccountSwitchMarkerStore = mockk(relaxed = true)

    @Before
    fun setup() {
        saveSyncDao = mockk(relaxed = true)
        pendingSyncQueueDao = mockk(relaxed = true)
        gameDao = mockk(relaxed = true)
        emulatorResolver = mockk(relaxed = true)
        savePathResolver = mockk(relaxed = true)
        userPreferencesRepository = mockk(relaxed = true)
        syncPreferencesRepository = mockk(relaxed = true)
        syncQueueManager = SyncQueueManager()
        mockApiClient = mockk(relaxed = true)
        apiClient = dagger.Lazy { mockApiClient }
        saveCacheDao = mockk(relaxed = true)
        saveCacheManager = mockk(relaxed = true)
        saveOwnershipTracker = mockk(relaxed = true)
        activeSaveRepository = mockk(relaxed = true)
        coEvery { activeSaveRepository.getActiveRow(any()) } returns null
        coEvery { activeSaveRepository.getActiveChannel(any()) } returns null
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Absent

        val prefs = UserPreferences(saveSyncEnabled = true)
        every { userPreferencesRepository.preferences } returns MutableStateFlow(prefs)

        coEvery { gameDao.getById(1L) } returns testGame

        orchestrator = SaveSyncOrchestrator(
            saveSyncDao = saveSyncDao,
            saveCacheDao = saveCacheDao,
            saveCacheManager = dagger.Lazy { saveCacheManager },
            activeSaveRepository = activeSaveRepository,
            serverSaveGate = ServerSaveGate(activeSaveRepository, saveSyncDao, syncPreferencesRepository),
            pendingSyncQueueDao = pendingSyncQueueDao,
            gameDao = gameDao,
            emulatorResolver = emulatorResolver,
            savePathResolver = savePathResolver,
            userPreferencesRepository = userPreferencesRepository,
            syncPreferencesRepository = syncPreferencesRepository,
            syncQueueManager = syncQueueManager,
            apiClient = apiClient,
            payloadCodec = com.nendo.argosy.data.sync.SyncPayloadCodec(com.squareup.moshi.Moshi.Builder().build()),
            saveHandlerRegistry = mockk(relaxed = true),
            saveAccessNotices = com.nendo.argosy.data.sync.SaveAccessNotices(),
            saveOwnershipTracker = saveOwnershipTracker,
            accountSwitchMarkerStore = switchMarkers,
            fileAccessLayer = fileAccessLayer,
            gameArtDao = mockk(relaxed = true),
            diskJudge = ActiveSaveDiskJudge(saveCacheDao, saveSyncDao, saveOwnershipTracker)
        )
    }

    @Test
    fun `refreshCacheFromSystem finishes the cache write when its caller is cancelled`() = runTest {
        val saveFile = File.createTempFile("refresh", ".srm").apply {
            writeText("save")
            deleteOnExit()
        }
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Found(saveFile.path)
        coEvery { saveOwnershipTracker.claim(any(), any()) } returns SaveClaim.Unowned
        coEvery { saveCacheDao.getMostRecent(any(), any()) } returns null
        coEvery { saveCacheDao.getMostRecentInChannel(any(), any(), any()) } returns null
        val writeStarted = CompletableDeferred<Unit>()
        var writeFinished = false
        coEvery {
            saveCacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            writeStarted.complete(Unit)
            delay(50)
            writeFinished = true
            SaveCacheManager.CacheResult.Created(0L)
        }

        val refresh = launch(Dispatchers.IO) {
            orchestrator.refreshCacheFromSystem(1L, "retroarch", null, null)
        }
        writeStarted.await()
        refresh.cancelAndJoin()

        assertTrue(writeFinished)
    }

    // --- syncSavesForNewDownload ---

    @Test
    fun `syncSavesForNewDownload places only the newest autosave and caches the rest as history`() = runTest {
        val olderAutosave = makeServerSave(id = 1L, fileName = "Pok\u00e9mon Violet [2024-01-15 12-00-00].srm", updatedAt = "2025-01-10T00:00:00Z")
        val newestAutosave = makeServerSave(id = 2L, fileName = "Pok\u00e9mon Violet.srm", updatedAt = "2025-01-15T00:00:00Z")
        val checkpoint = makeServerSave(id = 3L, fileName = "checkpoint.srm", updatedAt = "2025-02-01T00:00:00Z")
        coEvery { mockApiClient.checkSavesForGame(1L, 200L) } returns listOf(olderAutosave, newestAutosave, checkpoint)
        coEvery { mockApiClient.downloadToCache(any(), any(), any()) } returns 10L
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        orchestrator.syncSavesForNewDownload(1L, 200L, "yuzu")

        coVerify(exactly = 1) { mockApiClient.downloadSave(1L, "yuzu", "autosave", false, 2L) }
        coVerify(exactly = 1) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
        coVerify { mockApiClient.downloadToCache(1L, 1L, "autosave") }
        coVerify { mockApiClient.downloadToCache(3L, 1L, "checkpoint") }
        coVerify(exactly = 0) { mockApiClient.downloadToCache(2L, any(), any()) }
        coVerify(exactly = 0) { saveSyncDao.upsert(any()) }
    }

    @Test
    fun `syncSavesForNewDownload without an autosave places the newest save in its own slot`() = runTest {
        val serverSave = makeServerSave(id = 1L, fileName = "Ch\u00e9ckpoint.srm")
        coEvery { mockApiClient.checkSavesForGame(1L, 200L) } returns listOf(serverSave)
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        orchestrator.syncSavesForNewDownload(1L, 200L, "yuzu")

        coVerify(exactly = 1) { mockApiClient.downloadSave(1L, "yuzu", "Ch\u00e9ckpoint", false, 1L) }
    }

    @Test
    fun `syncSavesForNewDownload keeps history even when placing the head fails`() = runTest {
        val older = makeServerSave(id = 1L, fileName = "Pok\u00e9mon Violet [2024-01-15 12-00-00].srm", updatedAt = "2025-01-10T00:00:00Z")
        val head = makeServerSave(id = 2L, fileName = "Pok\u00e9mon Violet.srm", updatedAt = "2025-01-15T00:00:00Z")
        coEvery { mockApiClient.checkSavesForGame(1L, 200L) } returns listOf(older, head)
        coEvery { mockApiClient.downloadToCache(any(), any(), any()) } returns 10L
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Error("network error")

        orchestrator.syncSavesForNewDownload(1L, 200L, "yuzu")

        coVerify { mockApiClient.downloadToCache(1L, 1L, "autosave") }
    }

    @Test
    fun `a game downloaded again gets the save of the slot it is on, and none of another slot`() = runTest {
        coEvery { activeSaveRepository.getActiveChannel(1L) } returns "checkpoint"
        val autosave = makeServerSave(id = 2L, fileName = "Pok\u00e9mon Violet.srm", updatedAt = "2025-02-01T00:00:00Z")
        val checkpoint = makeServerSave(id = 3L, fileName = "checkpoint.srm", updatedAt = "2025-01-01T00:00:00Z")
        coEvery { mockApiClient.checkSavesForGame(1L, 200L) } returns listOf(autosave, checkpoint)
        coEvery { mockApiClient.downloadToCache(any(), any(), any()) } returns 10L
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        orchestrator.syncSavesForNewDownload(1L, 200L, "yuzu")
        coVerify(exactly = 1) { mockApiClient.downloadSave(1L, "yuzu", "checkpoint", false, 3L) }

        coEvery { mockApiClient.checkSavesForGame(1L, 200L) } returns listOf(autosave)
        orchestrator.syncSavesForNewDownload(1L, 200L, "yuzu")
        coVerify(exactly = 1) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
        coVerify(exactly = 2) { mockApiClient.downloadToCache(2L, 1L, "autosave") }
    }

    @Test
    fun `syncSavesForNewDownload save sync disabled skips entirely`() = runTest {
        val disabledPrefs = UserPreferences(saveSyncEnabled = false)
        every { userPreferencesRepository.preferences } returns MutableStateFlow(disabledPrefs)

        orchestrator.syncSavesForNewDownload(1L, 200L, "yuzu")

        coVerify(exactly = 0) { mockApiClient.checkSavesForGame(any(), any()) }
    }

    // --- downloadPendingServerSaves ---

    private suspend fun slotsFetchedFor(vararg pending: SaveSyncEntity): List<String?> {
        val fetched = mutableListOf<String?>()
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns pending.toList()
        coEvery { mockApiClient.downloadSave(any(), any(), captureNullable(fetched), any(), any()) } returns SaveSyncResult.Success()
        orchestrator.downloadPendingServerSaves()
        return fetched
    }

    @Test
    fun `a game nobody chose a slot for gets its default save, in whatever order the slots come`() = runTest {
        val second = makeSyncEntity(id = 1L, gameId = 1L, channelName = "Second").copy(serverUpdatedAt = Instant.parse("2027-01-01T12:00:00Z"))
        val default = makeSyncEntity(id = 2L, gameId = 1L, channelName = "autosave").copy(serverUpdatedAt = Instant.parse("2027-01-01T11:00:00Z"))

        assertEquals(listOf("autosave"), slotsFetchedFor(second, default))
        assertEquals(listOf("autosave"), slotsFetchedFor(default, second))
    }

    @Test
    fun `a game with saves only in other slots gets the newest of them`() = runTest {
        val older = makeSyncEntity(id = 1L, gameId = 1L, channelName = "Second").copy(serverUpdatedAt = Instant.parse("2027-01-01T11:00:00Z"))
        val newer = makeSyncEntity(id = 2L, gameId = 1L, channelName = "Third").copy(serverUpdatedAt = Instant.parse("2027-01-01T12:00:00Z"))

        assertEquals(listOf("Third"), slotsFetchedFor(older, newer))
        assertEquals(listOf("Third"), slotsFetchedFor(newer, older))
    }

    @Test
    fun `downloadPendingServerSaves downloads all pending entities`() = runTest {
        val entity1 = makeSyncEntity(id = 1L, gameId = 1L)
        val entity2 = makeSyncEntity(id = 2L, gameId = 2L, channelName = "slot1")
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(entity1, entity2)
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        val result = orchestrator.downloadPendingServerSaves()

        assertEquals(2, result)
    }

    @Test
    fun `a disk holding the local form of the last transfer is not a local change`() = runTest {
        val entity = makeSyncEntity(id = 1L, gameId = 1L).copy(
            localSavePath = "/saves/game.srm",
            lastUploadedHash = "server-form",
            localContentHash = "local-form"
        )
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(entity)
        every { fileAccessLayer.exists("/saves/game.srm") } returns true
        coEvery { saveCacheManager.calculateLocalSaveHash("/saves/game.srm", 1L, "yuzu") } returns "local-form"
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        val result = orchestrator.downloadPendingServerSaves()

        assertEquals(1, result)
        coVerify(exactly = 0) { saveSyncDao.upsert(match { it.syncStatus == SaveSyncEntity.STATUS_CONFLICT }) }
    }

    @Test
    fun `a disk that moved since the last transfer is left as a conflict`() = runTest {
        val entity = makeSyncEntity(id = 1L, gameId = 1L).copy(
            localSavePath = "/saves/game.srm",
            lastUploadedHash = "server-form",
            localContentHash = "local-form"
        )
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(entity)
        every { fileAccessLayer.exists("/saves/game.srm") } returns true
        coEvery { saveCacheManager.calculateLocalSaveHash("/saves/game.srm", 1L, "yuzu") } returns "new-progress"

        val result = orchestrator.downloadPendingServerSaves()

        assertEquals(0, result)
        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a save on disk with no sync record is left as a conflict rather than overwritten`() = runTest {
        val untracked = makeSyncEntity(id = 1L, gameId = 1L)
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(untracked)
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Found("/saves/card.ps2")
        coEvery { saveCacheManager.probeLocalSave("/saves/card.ps2", 1L, "yuzu") } returns
            SaveCacheManager.LocalSaveProbe.Present("newer-local-progress")

        val result = orchestrator.downloadPendingServerSaves()

        assertEquals(0, result)
        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
        coVerify { saveSyncDao.upsert(match { it.id == 1L && it.syncStatus == SaveSyncEntity.STATUS_CONFLICT }) }
    }

    @Test
    fun `an unreadable save location with no sync record is left as a conflict`() = runTest {
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(makeSyncEntity(id = 1L, gameId = 1L))
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Unreadable("/saves")

        assertEquals(0, orchestrator.downloadPendingServerSaves())
        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a found save location holding nothing for this game is downloaded into`() = runTest {
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(makeSyncEntity(id = 1L, gameId = 1L))
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Found("/saves/card.ps2")
        coEvery { saveCacheManager.probeLocalSave("/saves/card.ps2", 1L, "yuzu") } returns
            SaveCacheManager.LocalSaveProbe.Absent
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        assertEquals(1, orchestrator.downloadPendingServerSaves())
    }

    @Test
    fun `a save with a transferred hash is judged by its hash, not by presence on disk`() = runTest {
        val synced = makeSyncEntity(id = 1L, gameId = 1L).copy(localContentHash = "local-form")
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(synced)
        coEvery {
            savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveLookup.Found("/saves/card.ps2")
        coEvery { saveCacheManager.probeLocalSave(any(), any(), any()) } returns
            SaveCacheManager.LocalSaveProbe.Present("local-form")
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        assertEquals(1, orchestrator.downloadPendingServerSaves())
    }

    private fun activeAutosave(cachedAt: String) =com.nendo.argosy.data.local.entity.SaveCacheEntity(
        id = 50L,
        gameId = 1L,
        emulatorId = "yuzu",
        cachedAt = java.time.Instant.parse(cachedAt),
        saveSize = 10,
        cachePath = "x/save.zip",
        channelName = "autosave"
    )

    @Test
    fun `an older save in the ROM-named slot is not placed over a newer active autosave`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(1L) } returns activeAutosave("2026-10-27T07:39:57Z")
        val legacySlot = makeSyncEntity(id = 7L, channelName = "Pokemon Violet").copy(
            serverUpdatedAt = java.time.Instant.parse("2026-06-01T00:01:24Z")
        )
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(legacySlot)

        val result = orchestrator.downloadPendingServerSaves()

        assertEquals(0, result)
        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
        coVerify { saveSyncDao.upsert(match { it.id == 7L && it.syncStatus == SaveSyncEntity.STATUS_SYNCED }) }
    }

    @Test
    fun `a pending save with no server time is downloaded, never settled from its local time`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(1L) } returns activeAutosave("2026-10-27T07:39:57Z")
        val unknownTime = makeSyncEntity(id = 7L).copy(
            localUpdatedAt = java.time.Instant.parse("2026-06-01T00:01:24Z")
        )
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(unknownTime)
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        assertEquals(1, orchestrator.downloadPendingServerSaves())
        coVerify(exactly = 0) { saveSyncDao.upsert(match { it.id == 7L && it.syncStatus == SaveSyncEntity.STATUS_SYNCED }) }
    }

    @Test
    fun `a superseded save still awaiting a conflict decision keeps its conflict`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(1L) } returns activeAutosave("2026-10-27T07:39:57Z")
        val conflicted = makeSyncEntity(id = 7L).copy(
            serverUpdatedAt = java.time.Instant.parse("2026-06-01T00:01:24Z"),
            syncStatus = SaveSyncEntity.STATUS_CONFLICT
        )
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(conflicted)

        assertEquals(0, orchestrator.downloadPendingServerSaves())
        coVerify(exactly = 0) { saveSyncDao.upsert(any()) }
    }

    @Test
    fun `a newer save in the ROM-named slot replaces the active autosave`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(1L) } returns activeAutosave("2026-06-01T00:00:00Z")
        val legacySlot = makeSyncEntity(id = 7L, channelName = "Pokemon Violet").copy(
            serverUpdatedAt = java.time.Instant.parse("2026-10-27T07:39:57Z")
        )
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(legacySlot)
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        val result = orchestrator.downloadPendingServerSaves()

        assertEquals(1, result)
    }

    @Test
    fun `a server save from the same moment as the active save is not placed again`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(1L) } returns activeAutosave("2026-10-27T07:39:57Z")
        val autosave = makeSyncEntity(id = 7L).copy(
            serverUpdatedAt = java.time.Instant.parse("2026-10-27T07:39:57Z")
        )
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(autosave)

        assertEquals(0, orchestrator.downloadPendingServerSaves())
        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a pending save for a slot that is not active stays on the server`() = runTest {
        coEvery { activeSaveRepository.getActiveRow(1L) } returns activeAutosave("2026-06-01T00:00:00Z")
        val otherSlot = makeSyncEntity(id = 8L, channelName = "checkpoint").copy(
            serverUpdatedAt = java.time.Instant.parse("2026-10-27T07:39:57Z")
        )
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(otherSlot)

        assertEquals(0, orchestrator.downloadPendingServerSaves())
        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { saveSyncDao.upsert(any()) }
    }

    @Test
    fun `downloadPendingServerSaves download failure does not count as success`() = runTest {
        val entity = makeSyncEntity(id = 1L, gameId = 1L)
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(entity)
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Error("failed")

        val result = orchestrator.downloadPendingServerSaves()

        assertEquals(0, result)
    }

    @Test
    fun `downloadPendingServerSaves empty pending list is no-op`() = runTest {
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns emptyList()

        val result = orchestrator.downloadPendingServerSaves()

        assertEquals(0, result)
        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `downloadPendingServerSaves NeedsHardcoreResolution parks row and drops from queue`() = runTest {
        val entity = makeSyncEntity(id = 1L, gameId = 1L)
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(entity)
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns
            SaveSyncResult.NeedsHardcoreResolution(
                tempFilePath = "/tmp/save",
                gameId = 1L,
                gameName = testGame.title,
                emulatorId = "yuzu",
                targetPath = "/storage/saves/save.srm",
                isFolderBased = false,
                channelName = null
            )

        val result = orchestrator.downloadPendingServerSaves()

        assertEquals(0, result)
        assertEquals(emptyList<com.nendo.argosy.data.sync.SyncOperation>(),
            syncQueueManager.state.value.operations.filter { it.gameId == 1L })
        coVerify { saveSyncDao.upsert(match { it.id == 1L && it.syncStatus == SaveSyncEntity.STATUS_NEEDS_HARDCORE_RESOLUTION }) }
    }

    // --- helpers ---

    private fun makeServerSave(
        id: Long,
        fileName: String,
        updatedAt: String = "2025-01-15T12:00:00Z"
    ) = RomMSave(
        id = id,
        romId = 200L,
        userId = 1L,
        emulator = "yuzu",
        fileName = fileName,
        updatedAt = updatedAt
    )

    private fun makeSyncEntity(
        id: Long = 1L,
        gameId: Long = 1L,
        channelName: String? = null
    ) = SaveSyncEntity(
        id = id,
        gameId = gameId,
        rommId = 200L,
        emulatorId = "yuzu",
        channelName = channelName,
        rommSaveId = id,
        syncStatus = SaveSyncEntity.STATUS_SERVER_NEWER
    )

    private fun makePendingItem(
        id: Long,
        gameId: Long
    ) = PendingSyncQueueEntity(
        id = id,
        gameId = gameId,
        rommId = 200L,
        syncType = SyncType.SAVE_FILE,
        priority = SyncPriority.SAVE_FILE,
        payloadJson = """{"emulatorId":"yuzu"}"""
    )

    @Test
    fun `a scan leaves a save with an open choice alone under either Secure Saves setting`() = runTest {
        val disk = java.io.File.createTempFile("save", ".srm").apply { deleteOnExit() }
        coEvery { gameDao.getDownloadedRommGameIds() } returns listOf(1L)
        coEvery { gameDao.getByIds(any()) } returns listOf(testGame)
        coEvery { mockApiClient.resolveEmulatorForGame(any()) } returns "eden"
        coEvery { savePathResolver.discoverSavePath(any(), any(), any(), any(), any(), any(), any(), any()) } returns disk.path
        coEvery { savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any()) } returns
            SaveLookup.Found(disk.path)
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns SaveSyncEntity(
            id = 1L, gameId = 1L, rommId = 200L, emulatorId = "eden", channelName = "autosave", rommSaveId = 60L,
            localSavePath = disk.path, syncStatus = SaveSyncEntity.STATUS_CONFLICT
        )
        orchestrator.asksBeforeReplacing = true

        assertEquals(0, orchestrator.scanAndQueueLocalChanges(secureSaves = true))
        assertEquals(0, orchestrator.scanAndQueueLocalChanges(secureSaves = false))
        coVerify(exactly = 0) { pendingSyncQueueDao.insert(any()) }
        coVerify(exactly = 0) { saveCacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a scan asks when the save moved to another core's folder and differs`() = runTest {
        val disk = java.io.File(kotlin.io.path.createTempDirectory("new").toFile(), "game.srm").apply { writeText("blank") }
        val old = java.io.File(kotlin.io.path.createTempDirectory("old").toFile(), "game.srm").apply { writeText("good") }
        coEvery { gameDao.getDownloadedRommGameIds() } returns listOf(1L)
        coEvery { gameDao.getByIds(any()) } returns listOf(testGame)
        coEvery { mockApiClient.resolveEmulatorForGame(any()) } returns "retroarch"
        coEvery { savePathResolver.discoverSavePath(any(), any(), any(), any(), any(), any(), any(), any()) } returns disk.path
        coEvery { savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any()) } returns
            SaveLookup.Found(disk.path)
        coEvery { saveCacheManager.calculateLocalSaveHash(disk.path, any(), any()) } returns "blank"
        coEvery { saveCacheManager.calculateLocalSaveHash(old.path, any(), any()) } returns "good"
        coEvery { saveOwnershipTracker.claim(any(), any()) } returns com.nendo.argosy.data.sync.SaveClaim.Unowned
        coEvery { saveCacheDao.getActive(any(), any()) } returns null
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns SaveSyncEntity(
            id = 1L, gameId = 1L, rommId = 200L, emulatorId = "retroarch", channelName = "autosave", rommSaveId = 60L,
            localSavePath = old.path, syncStatus = SaveSyncEntity.STATUS_SYNCED
        )
        orchestrator.asksBeforeReplacing = true

        assertEquals(0, orchestrator.scanAndQueueLocalChanges(secureSaves = true))
        assertEquals(0, orchestrator.scanAndQueueLocalChanges(secureSaves = false))
        coVerify(exactly = 2) {
            saveSyncDao.upsert(match { it.syncStatus == SaveSyncEntity.STATUS_CONFLICT && it.rommSaveId == 60L && it.localSavePath == disk.path })
        }
        coVerify(exactly = 0) { pendingSyncQueueDao.insert(any()) }
    }

    private fun savedIn(folder: String, hash: String): String {
        val file = java.io.File(kotlin.io.path.createTempDirectory(folder).toFile(), "game.srm").apply { writeText(hash) }
        coEvery { saveCacheManager.calculateLocalSaveHash(file.path, any(), any()) } returns hash
        every { fileAccessLayer.exists(file.path) } returns true
        return file.path
    }

    private fun theGameUses(path: String) {
        orchestrator.asksBeforeReplacing = true
        coEvery { savePathResolver.discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any()) } returns SaveLookup.Found(path)
        coEvery { saveCacheDao.getAllByGameAndHash(any(), any(), any()) } returns emptyList()
        coEvery { saveCacheDao.getActive(any(), any()) } returns null
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()
    }

    @Test
    fun `a background download asks when the game saved in another core's folder than the row names`() = runTest {
        val old = savedIn("pce-fast", "placed")
        val used = savedIn("pce", "progress")
        theGameUses(used)
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(
            makeSyncEntity(id = 1L).copy(emulatorId = "retroarch", localSavePath = old, lastUploadedHash = "placed", localContentHash = "placed")
        )

        assertEquals(0, orchestrator.downloadPendingServerSaves())

        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
        coVerify { saveSyncDao.upsert(match { it.syncStatus == SaveSyncEntity.STATUS_CONFLICT && it.localSavePath == used && it.rommSaveId == 1L }) }
    }

    @Test
    fun `a background download still replaces a save the server has`() = runTest {
        onePendingDownload()

        assertEquals(1, orchestrator.downloadPendingServerSaves())
    }

    @Test
    fun `progress in the folder the emulator uses now is seen although sync remembers another`() = runTest {
        val old = savedIn("before", "placed")
        val used = savedIn("now", "progress")
        theGameUses(used)
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(
            makeSyncEntity(id = 1L).copy(localSavePath = old, lastUploadedHash = "placed", localContentHash = "placed")
        )

        assertEquals(0, orchestrator.downloadPendingServerSaves())
        coVerify { saveSyncDao.upsert(match { it.syncStatus == SaveSyncEntity.STATUS_CONFLICT && it.localSavePath == used }) }
    }

    private suspend fun launchWithOpenQuestion(stored: String): SaveSyncOrchestrator.DiskCheck {
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns
            makeSyncEntity(id = 1L).copy(emulatorId = "retroarch", localSavePath = stored, syncStatus = SaveSyncEntity.STATUS_CONFLICT)
        coEvery { saveOwnershipTracker.claim(any(), any()) } returns com.nendo.argosy.data.sync.SaveClaim.Unowned
        return orchestrator.checkDiskAgainstActive(testGame, "retroarch", null, secureSaves = true, ownerUserId = null)
    }

    @Test
    fun `an open question shows the save the game uses when the stored one is a copy of the server's`() = runTest {
        val old = savedIn("pce-fast", "placed")
        val used = savedIn("pce", "progress")
        theGameUses(used)
        coEvery { saveCacheDao.getAllByGameAndHash(any(), any(), "placed") } returns listOf(activeAutosave("2025-01-01T00:00:00Z").copy(rommSaveId = 8L))

        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(used), launchWithOpenQuestion(old))
    }

    @Test
    fun `an open question stays with the save the game wrote when it never reached the server`() = runTest {
        val written = savedIn("override", "progress")
        val core = savedIn("core", "other")
        theGameUses(core)

        assertEquals(SaveSyncOrchestrator.DiskCheck.Undecided(written), launchWithOpenQuestion(written))
    }

    @Test
    fun `a newly downloaded game does not lose a save the server never had`() = runTest {
        val used = savedIn("core", "progress")
        theGameUses(used)
        coEvery { mockApiClient.checkSavesForGame(1L, 200L) } returns listOf(makeServerSave(id = 2L, fileName = "Pokemon Violet.srm"))
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns null

        orchestrator.syncSavesForNewDownload(1L, 200L, "retroarch")

        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any()) }
        coVerify { saveSyncDao.upsert(match { it.syncStatus == SaveSyncEntity.STATUS_CONFLICT && it.localSavePath == used && it.rommSaveId == 2L }) }
    }

    private fun syncRemembers(path: String, hash: String) {
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(1L, "retroarch", "autosave", any()) } returns
            makeSyncEntity(id = 1L).copy(
                emulatorId = "retroarch", localSavePath = path, syncStatus = SaveSyncEntity.STATUS_SYNCED,
                lastUploadedHash = hash, localContentHash = hash
            )
    }

    @Test
    fun `Sync and the conflict list find the save the game uses and open the question with it`() = runTest {
        val used = savedIn("pce", "progress")
        theGameUses(used)
        syncRemembers(savedIn("pce-fast", "placed"), "placed")

        assertTrue(orchestrator.asksAboutMovedSave(1L, "retroarch", null))

        coVerify { saveSyncDao.upsert(match { it.syncStatus == SaveSyncEntity.STATUS_CONFLICT && it.localSavePath == used }) }
    }

    @Test
    fun `Sync and the conflict list ask nothing when both folders hold the same save`() = runTest {
        theGameUses(savedIn("pce", "placed"))
        syncRemembers(savedIn("pce-fast", "placed"), "placed")

        assertEquals(false, orchestrator.asksAboutMovedSave(1L, "retroarch", null))

        coVerify(exactly = 0) { saveSyncDao.upsert(any()) }
    }

    @Test
    fun `an open question is found for Sync while the game has a save on disk`() = runTest {
        val used = savedIn("pce", "progress")
        theGameUses(used)
        syncRemembers(used, "progress")
        val open = makeSyncEntity(id = 1L).copy(
            emulatorId = "retroarch", localSavePath = used, syncStatus = SaveSyncEntity.STATUS_CONFLICT, rommSaveId = 8L
        )
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(1L, "retroarch", "autosave", any()) } returns open

        assertEquals(used, orchestrator.openQuestion(1L, "retroarch", null)?.savePath)

    }

    @Test
    fun `Android's Sync never stops for an open question`() = runTest {
        orchestrator.asksBeforeReplacing = false
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns
            makeSyncEntity(id = 1L).copy(syncStatus = SaveSyncEntity.STATUS_CONFLICT)

        assertEquals(null, orchestrator.openQuestion(1L, "retroarch", null))

        coVerify(exactly = 0) { saveSyncDao.upsert(any()) }
    }

    @Test
    fun `Sync finds no question when nothing is open`() = runTest {
        val used = savedIn("pce", "placed")
        theGameUses(used)
        syncRemembers(used, "placed")

        assertEquals(null, orchestrator.openQuestion(1L, "retroarch", null))
    }

    private fun onePendingDownload(): SaveSyncEntity {
        val used = savedIn("pce", "placed")
        theGameUses(used)
        val row = makeSyncEntity(id = 1L).copy(emulatorId = "retroarch", localSavePath = used, lastUploadedHash = "placed", localContentHash = "placed")
        coEvery { saveSyncDao.getPendingDownloads(any()) } returns listOf(row)
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns row
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()
        return row
    }

    private suspend fun fetchesNothing() {
        assertEquals(0, orchestrator.downloadPendingServerSaves())
        coVerify(exactly = 0) { mockApiClient.downloadSave(any(), any(), any(), any(), any(), any(), any()) }
        assertTrue(syncQueueManager.state.value.operations.isEmpty())
    }

    @Test
    fun `a pending download the player decided on since the list was made is not fetched`() = runTest {
        val row = onePendingDownload()
        for (now in listOf(row.copy(syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD), row.copy(syncStatus = SaveSyncEntity.STATUS_CONFLICT), row.copy(rommSaveId = 99L), null)) {
            coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns now
            fetchesNothing()
        }
    }

    @Test
    fun `nothing is fetched under a running game, for another account or while its save is in use`() = runTest {
        onePendingDownload()
        every { switchMarkers.isPlaying(1L) } returns true
        fetchesNothing()
        every { switchMarkers.isPlaying(1L) } returns false

        com.nendo.argosy.data.sync.SaveSendGate.ifFree(1L) { fetchesNothing() }

        coEvery { syncPreferencesRepository.getRommUserId() } returnsMany listOf(7L, 8L)
        fetchesNothing()
    }

    @Test
    fun `a download under way learns that the game started or the player decided`() = runTest {
        val row = onePendingDownload()
        val wanted = mutableListOf<Boolean>()
        coEvery { mockApiClient.downloadSave(any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            val stillWanted = arg<(suspend () -> Boolean)?>(6)!!
            wanted += stillWanted()
            every { switchMarkers.isPlaying(1L) } returns true
            wanted += stillWanted()
            every { switchMarkers.isPlaying(1L) } returns false
            coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns row.copy(syncStatus = SaveSyncEntity.STATUS_CONFLICT)
            wanted += stillWanted()
            SaveSyncResult.Error("not written")
        }

        assertEquals(0, orchestrator.downloadPendingServerSaves())

        assertEquals(listOf(true, false, false), wanted)
        assertTrue(syncQueueManager.state.value.operations.isEmpty())
    }
}
