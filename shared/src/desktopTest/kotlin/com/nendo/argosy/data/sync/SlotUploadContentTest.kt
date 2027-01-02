package com.nendo.argosy.data.sync

import com.nendo.argosy.data.emulator.OpenSessionGuard
import com.nendo.argosy.data.local.ALauncherDatabase
import com.nendo.argosy.data.local.DesktopDatabaseFactory
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.PendingSyncQueueEntity
import com.nendo.argosy.data.local.entity.PlatformEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.local.entity.SyncPriority
import com.nendo.argosy.data.local.entity.SyncStatus as QueueStatus
import com.nendo.argosy.data.local.entity.SyncType
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.preferences.SyncPreferences
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.remote.romm.ConnectionState
import com.nendo.argosy.data.remote.romm.RomMRepository
import com.nendo.argosy.data.repository.ActiveSaveRepository
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncApiClient
import com.nendo.argosy.data.repository.SaveSyncOrchestrator
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.repository.SaveSyncResult
import com.nendo.argosy.data.sync.strategy.LocalSaveState
import com.nendo.argosy.data.sync.strategy.ReconcileAction
import com.nendo.argosy.data.sync.strategy.ReconcileOperation
import com.nendo.argosy.domain.usecase.savechannel.ActivateSaveChannelUseCase
import com.nendo.argosy.domain.usecase.savechannel.CreateSaveChannelUseCase
import com.nendo.argosy.domain.usecase.savechannel.SaveChannelContext
import com.nendo.argosy.domain.usecase.savechannel.SaveChannelContextResolver
import com.squareup.moshi.Moshi
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

class SlotUploadContentTest {

    private class Stored(val content: String, val at: Instant)

    private val dir: File = createTempDirectory("argosy-slots").toFile()
    private val db: ALauncherDatabase = DesktopDatabaseFactory.create(File(dir, "test.db"))
    private val disk = File(dir, "game.srm")
    private val romM = mutableMapOf<String, MutableList<Stored>>()
    private var clock: Instant = Instant.parse("2026-12-31T10:00:00Z")

    private val prefs = mockk<SyncPreferencesRepository>(relaxed = true) {
        every { preferences } returns MutableStateFlow(SyncPreferences(saveSyncEnabled = true, rommUserId = OWNER))
        coEvery { getRommUserId() } returns OWNER
    }
    private val codec = SyncPayloadCodec(Moshi.Builder().build())
    private val activeSaves = ActiveSaveRepository(db.saveCacheDao(), db.saveChannelDao(), prefs)
    private val slotContext = mockk<SaveChannelContextResolver> {
        coEvery { resolve(any(), any()) } returns SaveChannelContext(GAME, null, null, null, null, null, supportsStates = false)
    }
    private val noSession = mockk<OpenSessionGuard> { coEvery { holdOn(any()) } returns null }
    private val switchSlot = ActivateSaveChannelUseCase(activeSaves, mockk(), slotContext, noSession)
    private val newSlot = CreateSaveChannelUseCase(activeSaves, mockk(), mockk(), slotContext, noSession)
    private val cacheManager = mockk<SaveCacheManager>(relaxed = true) {
        coEvery { cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            SaveCacheManager.CacheResult.Created(0L, keep(arg(3)))
        }
        coEvery { getCachesForGameOnce(GAME) } coAnswers { kept() }
        every { getCacheFile(any()) } answers { File(dir, firstArg<SaveCacheEntity>().cachePath) }
    }
    private val repository = mockk<SaveSyncRepository>(relaxed = true) {
        every { getApi() } returns null
        coEvery { checkForConflict(any(), any(), any()) } returns null
        coEvery { uploadSave(any(), any(), any(), any(), any(), any(), any()) } coAnswers { store(thirdArg(), disk) }
        coEvery { uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            store(arg(3), arg(4))
        }
    }
    private val orchestrator = SaveSyncOrchestrator(
        db.saveSyncDao(), db.saveCacheDao(), { cacheManager }, activeSaves, mockk(relaxed = true), db.pendingSyncQueueDao(),
        db.gameDao(), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), prefs, mockk(relaxed = true),
        { mockk(relaxed = true) }, codec, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
    )
    private val applier = ReconcileEffectApplier(
        db.pendingSyncQueueDao(), db.saveSyncDao(), db.gameDao(), db.pendingConflictDao(), mockk(relaxed = true),
        { repository }, { cacheManager }, codec, prefs, mockk(relaxed = true), db.saveCacheDao()
    )
    private val inventory = NegotiateInventory(
        db.saveSyncDao(), db.saveCacheDao(), db.gameDao(), activeSaves, prefs, mockk(relaxed = true), mockk(relaxed = true)
    )
    private val coordinator = SyncCoordinator(
        pendingSyncQueueDao = db.pendingSyncQueueDao(),
        saveCacheDao = db.saveCacheDao(),
        saveSyncDao = db.saveSyncDao(),
        emulatorSaveConfigDao = mockk(relaxed = true),
        gameDao = db.gameDao(),
        activeSaveRepository = activeSaves,
        romMRepository = { mockk<RomMRepository>(relaxed = true) { every { connectionState } returns MutableStateFlow(ConnectionState.Connected("5.5.2")) } },
        saveSyncRepository = { repository },
        saveCacheManager = { cacheManager },
        stateCacheManager = { mockk(relaxed = true) },
        syncQueueManager = SyncQueueManager(),
        syncPreferencesRepository = prefs,
        payloadCodec = codec,
        savePathResolver = mockk(relaxed = true),
        strategySelector = mockk(relaxed = true),
        pendingConflictDao = db.pendingConflictDao(),
        reconcileEffectApplier = applier,
        saveRecoveryGate = mockk(relaxed = true),
        screenshotUploads = mockk(relaxed = true),
        rommApiProvider = mockk(relaxed = true),
        accountSwitchMarkerStore = mockk(relaxed = true),
        syncStatesOnSessionEndUseCase = { mockk(relaxed = true) },
        negotiateInventory = inventory,
        gameArtDao = mockk(relaxed = true),
        snapshotRouter = { mockk(relaxed = true) }
    )

    @BeforeTest
    fun setUp() = runBlocking {
        db.platformDao().insert(
            PlatformEntity(id = 1, slug = "snes", name = "SNES", shortName = "SNES", romExtensions = "sfc", lastScanned = clock, gameCount = 1)
        )
        db.gameDao().insert(
            GameEntity(
                id = GAME, title = "Harbor", sortTitle = "harbor", platformId = 1, platformSlug = "snes", rommId = ROM, igdbId = null,
                localPath = "/roms/Harbor.sfc", source = GameSource.ROMM_SYNCED
            )
        )
        Unit
    }

    @AfterTest
    fun tearDown() {
        db.close()
        dir.deleteRecursively()
    }

    private fun tick(): Instant = clock.plusSeconds(60).also { clock = it }

    private fun store(channel: String?, file: File): SaveSyncResult {
        romM.getOrPut(SaveSyncApiClient.syncKeyOf(channel)) { mutableListOf() } += Stored(file.readText(), tick())
        return SaveSyncResult.Success(rommSaveId = 1L)
    }

    private fun newestOn(slot: String): String? = romM[slot]?.maxByOrNull { it.at }?.content

    private suspend fun kept(): List<SaveCacheEntity> = LATEST_FIRST.flatMap { slot ->
        if (slot == null) db.saveCacheDao().getNeedingRemoteSync().filter { it.channelName == null }
        else db.saveCacheDao().getAllInChannel(GAME, OWNER, slot)
    }

    private suspend fun keep(channel: String?, flagged: Boolean = false): Long {
        val at = tick()
        val name = "kept-${at.epochSecond}.srm"
        disk.copyTo(File(dir, name))
        val id = db.saveCacheDao().insert(
            SaveCacheEntity(
                gameId = GAME, emulatorId = EMULATOR, cachedAt = at, saveSize = disk.length(), cachePath = name, contentHash = disk.readText(),
                channelName = channel, needsRemoteSync = flagged, ownerUserId = OWNER
            )
        )
        activeSaves.activateCache(GAME, id)
        return id
    }

    private suspend fun playOffline(slot: String, content: String) {
        if (slot in activeSaves.registeredChannels(GAME)) switchSlot(GAME, slot) else newSlot(GAME, slot)
        disk.writeText(content)
        if (db.saveSyncDao().getByGameEmulatorAndChannel(GAME, EMULATOR, slot, OWNER) == null) {
            db.saveSyncDao().upsert(
                SaveSyncEntity(
                    gameId = GAME, rommId = ROM, emulatorId = EMULATOR, channelName = slot, localSavePath = disk.path,
                    syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD, ownerUserId = OWNER
                )
            )
        }
        orchestrator.queueUpload(GAME, EMULATOR, disk.path, slot)
    }

    private fun answerOf(state: LocalSaveState): ReconcileAction {
        val stored = romM[state.slot]?.maxByOrNull { it.at } ?: return ReconcileAction.UPLOAD
        return if (stored.content == state.contentHash) ReconcileAction.NO_OP else ReconcileAction.UPLOAD
    }

    private suspend fun negotiate() = inventory.build(secureSaves = true).forEach { state ->
        applier.apply(
            ReconcileOperation(answerOf(state), state.romId, fileName = state.fileName, slot = state.slot, emulator = state.emulator),
            sessionId = null
        )
    }

    private suspend fun waitingRow(
        channel: String?,
        status: QueueStatus = QueueStatus.PENDING,
        owner: Long? = OWNER,
        cacheId: Long? = null
    ) =
        db.pendingSyncQueueDao().insert(
            PendingSyncQueueEntity(
                gameId = GAME, rommId = ROM, syncType = SyncType.SAVE_FILE, priority = SyncPriority.SAVE_FILE,
                payloadJson = codec.encode(SaveFilePayload(EMULATOR, channel)), status = status, ownerUserId = owner,
                cacheId = cacheId
            )
        )

    private fun twoSlotsOffline(first: String, second: String) = runBlocking {
        playOffline(first, "progress in $first")
        playOffline(second, "progress in $second")
        coordinator.processQueue()
        assertEquals("progress in $second", newestOn(second))

        repeat(2) {
            negotiate()
            coordinator.processQueue()
        }
        assertEquals("progress in $first", newestOn(first))
        assertEquals("progress in $second", newestOn(second))
    }

    @Test
    fun `the default slot then a named one played offline each reach RomM with their own save`() = twoSlotsOffline("autosave", "Second")

    @Test
    fun `a named slot then the default one played offline each reach RomM with their own save`() = twoSlotsOffline("Second", "autosave")

    @Test
    fun `a start that queues the default slot while another is in play sends the default slot's own save`() = runBlocking {
        playOffline("autosave", "default progress")
        playOffline("Second", "second progress")

        orchestrator.queueUpload(GAME, EMULATOR, disk.path, "autosave")
        coordinator.processQueue()

        assertEquals("default progress", newestOn("autosave"))
        assertEquals("default progress", db.saveCacheDao().getAllInChannel(GAME, OWNER, "autosave").single().contentHash)
    }

    @Test
    fun `a slot not in play without a kept version queues nothing and leaves the other upload waiting`() = runBlocking {
        playOffline("Second", "second progress")

        orchestrator.queueUpload(GAME, EMULATOR, disk.path, "autosave")
        coordinator.processQueue()

        assertEquals("second progress", newestOn("Second"))
        assertEquals(null, newestOn("autosave"))
    }

    @Test
    fun `a version waiting in another slot is locked when its upload is dropped`() = runBlocking {
        playOffline("autosave", "first")
        playOffline("Second", "second")
        assertTrue(db.saveCacheDao().getAllInChannel(GAME, OWNER, "autosave").single().isLocked)
        assertEquals(false, db.saveCacheDao().getAllInChannel(GAME, OWNER, "Second").single().isLocked)

        applier.apply(
            ReconcileOperation(ReconcileAction.UPLOAD, ROM, fileName = "Harbor.srm", slot = "autosave", emulator = EMULATOR), sessionId = null
        )
        assertTrue(db.saveCacheDao().getAllInChannel(GAME, OWNER, "Second").single().isLocked)
    }

    @Test
    fun `a new empty slot leaves the upload waiting for the default slot its own save`() = runBlocking {
        playOffline("autosave", "default progress")
        db.pendingSyncQueueDao().deleteByGameAndType(GAME, SyncType.SAVE_FILE, OWNER)
        waitingRow("autosave")
        newSlot(GAME, "Empty")
        disk.writeText("started from nothing")

        coordinator.processQueue()

        assertEquals("default progress", newestOn("autosave"))
    }

    @Test
    fun `an upload for a slot with no version kept sends nothing and goes`() = runBlocking {
        waitingRow(null)
        newSlot(GAME, "Empty")
        disk.writeText("started from nothing")

        coordinator.processQueue()

        assertEquals(emptyMap(), romM.toMap())
        assertEquals(emptyList(), db.pendingSyncQueueDao().getByGameId(GAME))
    }

    @Test
    fun `an upload for the slot in play still sends the save on disk`() = runBlocking {
        waitingRow(null)
        disk.writeText("on disk")

        coordinator.processQueue()

        assertEquals("on disk", newestOn("autosave"))
    }

    @Test
    fun `a flagged version without a slot is sent from its own file while another slot is in play`() = runBlocking {
        disk.writeText("hardcore progress")
        keep(null, flagged = true)
        playOffline("Second", "second")
        db.pendingSyncQueueDao().deleteByGameAndType(GAME, SyncType.SAVE_FILE, OWNER)

        coordinator.processQueue()

        assertEquals("hardcore progress", newestOn("autosave"))
    }

    @Test
    fun `a slot left after two sessions sends the later one`() = runBlocking {
        playOffline("autosave", "first session")
        playOffline("autosave", "second session")
        playOffline("Second", "second slot")

        orchestrator.queueUpload(GAME, EMULATOR, disk.path, "autosave")
        coordinator.processQueue()

        assertEquals("second session", newestOn("autosave"))
    }

    @Test
    fun `a waiting upload of a version without a slot is sent as the default slot`() = runBlocking {
        disk.writeText("kept without a slot")
        val version = keep(null)
        newSlot(GAME, "Empty")
        disk.writeText("started from nothing")
        waitingRow(null, cacheId = version)

        coordinator.processQueue()

        assertEquals("kept without a slot", newestOn("autosave"))
    }

    @Test
    fun `an upload cut off by a stop is sent by the next run`() = runBlocking {
        disk.writeText("on disk")
        waitingRow(null, QueueStatus.IN_PROGRESS)
        waitingRow(null, QueueStatus.IN_PROGRESS, owner = null)

        coordinator.processQueue()

        assertEquals(2, romM.getValue("autosave").size)
        assertEquals(emptyList(), db.pendingSyncQueueDao().getByGameId(GAME))
    }

    private companion object {
        const val GAME = 1L
        const val ROM = 100L
        const val OWNER = 7L
        const val EMULATOR = "retroarch"
        val LATEST_FIRST = listOf("autosave", "Second", null)
    }
}
