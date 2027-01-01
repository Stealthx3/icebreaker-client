package com.nendo.argosy.data.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.nendo.argosy.data.emulator.EmulatorResolver
import com.nendo.argosy.data.emulator.OpenSessionGuard
import com.nendo.argosy.data.emulator.PlaySessionTracker
import com.nendo.argosy.data.emulator.SessionEmulator
import com.nendo.argosy.data.emulator.SessionSaveFinalizer
import com.nendo.argosy.data.local.ALauncherDatabase
import com.nendo.argosy.data.local.DesktopDatabaseFactory
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.PlatformEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.preferences.AppPreferencesRepository
import com.nendo.argosy.data.preferences.BuiltinEmulatorPreferencesRepository
import com.nendo.argosy.data.preferences.ControlsPreferencesRepository
import com.nendo.argosy.data.preferences.DisplayPreferencesRepository
import com.nendo.argosy.data.preferences.JellyfinPreferencesRepository
import com.nendo.argosy.data.preferences.SessionPreferencesRepository
import com.nendo.argosy.data.preferences.SessionStateStore
import com.nendo.argosy.data.preferences.StoragePreferencesRepository
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.preferences.UserPreferencesRepository
import com.nendo.argosy.data.remote.romm.RomMRepository
import com.nendo.argosy.data.repository.ActiveSaveRepository
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncApiClient
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.repository.DiscoveredState
import com.nendo.argosy.data.repository.SaveSyncResult
import com.nendo.argosy.data.repository.StateCacheManager
import com.nendo.argosy.data.storage.DesktopFileAccessLayer
import com.nendo.argosy.data.sync.platform.PlatformSaveHandlerRegistry
import com.nendo.argosy.data.sync.platform.SigilCollect
import com.nendo.argosy.data.sync.platform.SigilSaveHandler
import com.nendo.argosy.data.sync.snapshot.SnapshotSyncEngine
import com.nendo.argosy.data.sync.snapshot.SnapshotSyncRouter
import com.nendo.argosy.domain.usecase.save.SyncSaveOnSessionEndUseCase
import com.nendo.argosy.domain.usecase.savechannel.ActivateSaveChannelUseCase
import com.nendo.argosy.domain.usecase.savechannel.CreateSaveChannelUseCase
import com.nendo.argosy.domain.usecase.savechannel.SaveChannelContext
import com.nendo.argosy.domain.usecase.savechannel.SaveChannelContextResolver
import com.nendo.argosy.domain.usecase.state.SyncStatesOnSessionEndUseCase
import com.nendo.argosy.platform.DesktopPlatformContext
import com.nendo.argosy.platform.PlatformApplication
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/**
 * One game on a temporary folder with the real database, slots, version store, stored session
 * and session end. RomM and the emulator's save path are stand-ins.
 */
class SlotBench {
    data class Sent(val slot: String?, val content: String)

    private class FailingReads(dao: SaveCacheDao) : SaveCacheDao by dao {
        private val rows = dao
        var left = 0

        override suspend fun getActive(gameId: Long, ownerUserId: Long?): SaveCacheEntity? {
            if (left > 0) {
                left--
                throw IOException("database is locked")
            }
            return rows.getActive(gameId, ownerUserId)
        }
    }

    private val dir: File = createTempDirectory("argosy-session-slot").toFile()
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val db: ALauncherDatabase = DesktopDatabaseFactory.create(File(dir, "test.db"))
    val disk = File(dir, "saves/Harbor.srm").apply { parentFile.mkdirs() }
    val sent = mutableListOf<Sent>()
    val application = PlatformApplication(
        DesktopPlatformContext(platformFilesDir = File(dir, "files").apply { mkdirs() }, platformCacheDir = File(dir, "cache").apply { mkdirs() })
    )
    private val store = PreferenceDataStoreFactory.create(scope = storeScope) { File(dir, "settings.preferences_pb") }
    private val syncPrefs = SyncPreferencesRepository(store)
    private val versionRows = FailingReads(db.saveCacheDao())
    var failingSlotReads by versionRows::left
    val preferences = UserPreferencesRepository(
        DisplayPreferencesRepository(store), syncPrefs, ControlsPreferencesRepository(store), StoragePreferencesRepository(store),
        AppPreferencesRepository(store), BuiltinEmulatorPreferencesRepository(store), SessionPreferencesRepository(store),
        JellyfinPreferencesRepository(store)
    )
    val slots = ActiveSaveRepository(versionRows, db.saveChannelDao(), syncPrefs)
    private val slotContext = mockk<SaveChannelContextResolver> {
        coEvery { resolve(any(), any()) } returns SaveChannelContext(GAME, null, null, null, null, null, supportsStates = false)
    }
    private val noSession = mockk<OpenSessionGuard> { coEvery { holdOn(any()) } returns null }
    val chooseSlot = ActivateSaveChannelUseCase(slots, mockk(), slotContext, noSession)
    private val createSlot = CreateSaveChannelUseCase(slots, mockk(), mockk(), slotContext, noSession)
    val emulators = mockk<EmulatorResolver>(relaxed = true) {
        coEvery { resolveSessionEmulator(any(), any(), any(), any()) } returns SessionEmulator(PACKAGE, EMULATOR)
        coEvery { getEmulatorIdForGame(any(), any(), any()) } returns EMULATOR
    }
    val saves = mockk<SaveSyncRepository>(relaxed = true) {
        coEvery { discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
            if (disk.exists()) SaveLookup.Found(disk.path) else SaveLookup.Absent
        }
        coEvery { discoverSavePath(any(), any(), any(), any(), any(), any(), any(), any()) } answers { disk.path.takeIf { disk.exists() } }
        coEvery { uploadSave(any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            sent += Sent(thirdArg(), disk.readText())
            SaveSyncResult.Success(rommSaveId = 100L + sent.size)
        }
    }
    private val sigil = mockk<SigilSaveHandler>(relaxed = true) {
        every { unitsEnabled() } returns false
        every { routes(any(), any()) } returns false
        coEvery { collect(any(), any(), any()) } returns SigilCollect.NotRouted
    }
    private val stateOwners = mockk<StateOwnershipTracker>(relaxed = true) { coEvery { claim(any(), any()) } returns StateClaim.Mine }
    private val snapshots = mockk<SnapshotSyncEngine>(relaxed = true) { coEvery { isEligible(any()) } returns false }
    val stateSlots = mutableListOf<String?>()
    private val stateCache = mockk<StateCacheManager>(relaxed = true) {
        coEvery { discoverStatesForGame(any(), any(), any(), any(), any(), any()) } answers { listOf(DiscoveredState(disk, 0, Instant.now())) }
        coEvery { getStateBySlot(any(), any(), any(), any()) } returns null
        coEvery { cacheState(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            stateSlots += arg<String?>(7)
            null
        }
    }
    private val romM = mockk<RomMRepository>(relaxed = true) { every { isConnected() } returns true }
    val parts = Assembly(
        application, db.saveCacheDao(), db.saveChannelDao(), db.saveSyncDao(), db.pendingSyncQueueDao(), db.pendingConflictDao(), db.gameDao(),
        db.platformDao(), syncPrefs, preferences, slots, emulators, saves, sigil, snapshots, romM, stateCache, stateOwners,
        mockk<PlatformSaveHandlerRegistry>(relaxed = true) { every { getFolderHandler(any()) } returns null },
        mockk<SaveUnitResolver>(relaxed = true) { coEvery { resolveForSavePath(any(), any(), any(), any(), any()) } returns null }
    )
    private val versionStore: SaveCacheManager

    init {
        parts.add(slotContext)
        parts.build<DesktopFileAccessLayer>()
        parts.build<SaveArchiver>()
        versionStore = parts.build()
        parts.build<SnapshotSyncRouter>()
        parts.build<MisplacedSaveGuard>()
        parts.build<SyncSaveOnSessionEndUseCase>()
        parts.build<SessionSaveFinalizer>()
        parts.build<SyncStatesOnSessionEndUseCase>()
    }

    suspend fun open() {
        syncPrefs.setSaveSyncEnabled(true)
        db.platformDao().insert(
            PlatformEntity(id = 1, slug = "snes", name = "SNES", shortName = "SNES", romExtensions = "sfc", lastScanned = Instant.EPOCH, gameCount = 1)
        )
        db.gameDao().insert(
            GameEntity(
                id = GAME, title = "Harbor", sortTitle = "harbor", platformId = 1, platformSlug = "snes", rommId = 100, igdbId = null,
                localPath = File(dir, "Harbor.sfc").apply { writeText("game") }.path, source = GameSource.ROMM_SYNCED
            )
        )
    }

    fun close() {
        db.close()
        storeScope.cancel()
        dir.deleteRecursively()
    }

    /**
     * A tracker of a newly started app. The stored session and the slots carry over.
     */
    fun startApp(): PlaySessionTracker = Assembly(SaveRecoveryGate()).let { fresh ->
        parts.copyTo(fresh)
        fresh.build()
    }

    /**
     * The parts of a running app around [tracker], open-session check included.
     */
    fun appAround(tracker: PlaySessionTracker): Assembly = Assembly(tracker).also(parts::copyTo)

    suspend fun startGame(tracker: PlaySessionTracker) {
        tracker.startSession(GAME, PACKAGE)
        withTimeout(10_000) { while (preferences.getPersistedSession() == null) delay(10) }
    }

    suspend fun play(content: String, tracker: PlaySessionTracker = startApp()) {
        startGame(tracker)
        disk.writeText(content)
        tracker.endSession()
    }

    suspend fun switchTo(slot: String?) {
        chooseSlot(GAME, slot)
        val placed = slots.getActiveRow(GAME)
        if (placed == null) disk.delete() else cacheFile(placed).copyTo(disk, overwrite = true)
    }

    /**
     * The version in play came from RomM, which hashes it differently from the save on disk.
     */
    suspend fun placedVersionHasServerHash() {
        val placed = checkNotNull(slots.getActiveRow(GAME))
        val onDisk = checkNotNull(versionStore.calculateLocalSaveHash(disk.path, GAME, EMULATOR))
        db.saveCacheDao().update(placed.copy(contentHash = "romm", identityHash = null, rommSaveId = 900))
        db.saveSyncDao().upsert(
            SaveSyncEntity(
                gameId = GAME, rommId = 100, emulatorId = EMULATOR, channelName = SaveSyncApiClient.syncKeyOf(placed.channelName ?: "autosave"),
                rommSaveId = 900, localContentHash = onDisk, syncStatus = SaveSyncEntity.STATUS_SYNCED
            )
        )
    }

    suspend fun newSlot(name: String) {
        createSlot(GAME, name)
        disk.delete()
    }

    /**
     * A version an earlier session left in the slot [name], which is now in play.
     */
    suspend fun slotWithVersion(name: String, content: String) {
        newSlot(name)
        disk.writeText(content)
        versionStore.cacheCurrentSave(GAME, EMULATOR, disk.path, channelName = name)
    }

    suspend fun versions(): Map<String, List<String>> = db.saveCacheDao().getByGame(GAME).sortedBy { it.id }
        .groupBy({ it.channelName ?: "no slot" }, { cacheFile(it).readText() })

    fun contentOf(version: SaveCacheEntity): String = cacheFile(version).readText()

    fun storedSlot(): String? = SessionStateStore(application).getChannelName()

    private fun cacheFile(version: SaveCacheEntity) = File(application.platformFilesDir, "save_cache/${version.cachePath}")

    companion object {
        const val GAME = 1L
        const val EMULATOR = "retroarch"
        const val PACKAGE = "org.libretro.RetroArch"
    }
}
