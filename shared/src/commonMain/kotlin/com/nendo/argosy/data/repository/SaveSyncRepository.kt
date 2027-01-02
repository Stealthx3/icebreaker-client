package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveCountByDevice
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.remote.romm.AccountApi
import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMCapabilities
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.sync.ConflictInfo
import com.nendo.argosy.data.sync.ConflictResolution
import com.nendo.argosy.data.sync.NegotiateInventory
import com.nendo.argosy.data.sync.SyncQueueManager
import com.nendo.argosy.data.sync.strategy.NegotiatorSaveSyncStrategy
import com.nendo.argosy.data.sync.strategy.ReconcileAction
import com.nendo.argosy.data.sync.strategy.SaveSyncStrategySelector
import com.nendo.argosy.data.sync.SyncQueueState
import com.nendo.argosy.domain.model.SaveSlotClassifier
import com.nendo.argosy.domain.model.SaveChoiceDetails
import com.nendo.argosy.domain.model.SyncProgress
import com.nendo.argosy.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

sealed class SaveSyncResult {
    data class Success(
        val rommSaveId: Long? = null,
        val serverTimestamp: Instant? = null,
        val noOp: Boolean = false
    ) : SaveSyncResult()
    data class Conflict(
        val gameId: Long,
        val localTimestamp: Instant,
        val serverTimestamp: Instant,
        val serverDeviceName: String? = null,
        val serverSaveId: Long? = null,
        val localContentHash: String? = null,
        val serverContentHash: String? = null,
        val isHardcoreDowngrade: Boolean = false,
        val isMisplaced: Boolean = false
    ) : SaveSyncResult()
    data class NeedsHardcoreResolution(
        val tempFilePath: String,
        val gameId: Long,
        val gameName: String,
        val emulatorId: String,
        val targetPath: String,
        val isFolderBased: Boolean,
        val channelName: String?,
        val serverSaveId: Long? = null
    ) : SaveSyncResult()
    data class Error(val message: String) : SaveSyncResult()
    data object NoSaveFound : SaveSyncResult()
    data object NotConfigured : SaveSyncResult()
}

sealed class PreLaunchSyncResult {
    data object NoConnection : PreLaunchSyncResult()
    data object TimedOut : PreLaunchSyncResult()
    data object NoServerSave : PreLaunchSyncResult()
    data object LocalIsNewer : PreLaunchSyncResult()
    data class ServerIsNewer(
        val serverTimestamp: Instant,
        val channelName: String?,
        val serverSaveId: Long? = null
    ) : PreLaunchSyncResult()
    data class LocalModified(
        val localSavePath: String,
        val serverTimestamp: Instant,
        val channelName: String?,
        val serverSaveId: Long? = null,
        val restoreFailed: Boolean = false,
        val snapshotConflict: Boolean = false,
        val hasTwoSaves: Boolean = false,
        val offersNewest: Boolean = false
    ) : PreLaunchSyncResult()
}

sealed class SyncAnalysis {
    data object NoConnection : SyncAnalysis()
    data object NoServerSave : SyncAnalysis()
    data object NoLocalSave : SyncAnalysis()
    data object InSync : SyncAnalysis()
    data class LocalNewer(
        val localSavePath: String,
        val channelName: String?
    ) : SyncAnalysis()
    data class ServerNewer(
        val serverSaveId: Long,
        val serverTimestamp: Instant,
        val channelName: String?
    ) : SyncAnalysis()
    data class Conflict(val info: ConflictInfo) : SyncAnalysis()
}

sealed class ForceSyncResult {
    data object AlreadyInSync : ForceSyncResult()
    data class Uploaded(val rommSaveId: Long?) : ForceSyncResult()
    data class Downloaded(val channelName: String?) : ForceSyncResult()
    data object SkippedByUser : ForceSyncResult()
    data object OpenQuestion : ForceSyncResult()
    data object NotConnected : ForceSyncResult()
    data object TwoFilesOnCard : ForceSyncResult()
    data object StillSending : ForceSyncResult()
    data class Error(val message: String) : ForceSyncResult()
}

enum class HardcoreResolutionChoice {
    KEEP_HARDCORE,
    DOWNGRADE_TO_CASUAL,
    KEEP_LOCAL
}

@Singleton
class SaveSyncRepository @Inject constructor(
    private val apiClient: SaveSyncApiClient,
    private val conflictResolver: SaveSyncConflictResolver,
    private val orchestrator: SaveSyncOrchestrator,
    private val entityManager: SaveSyncEntityManager,
    private val stateCacheManager: StateCacheManager,
    private val syncQueueManager: SyncQueueManager,
    private val saveSyncDao: SaveSyncDao,
    private val saveCacheDao: SaveCacheDao,
    private val syncPreferencesRepository: com.nendo.argosy.data.preferences.SyncPreferencesRepository,
    private val strategySelector: SaveSyncStrategySelector,
    private val negotiateInventory: NegotiateInventory,
    private val saveRecoveryGate: com.nendo.argosy.data.sync.SaveRecoveryGate,
    private val snapshotRouter: dagger.Lazy<com.nendo.argosy.data.sync.snapshot.SnapshotSyncRouter>
) {
    internal var asksBeforeReplacing = com.nendo.argosy.platform.PlatformFeatures.asksBeforeReplacingSaves
    private val DESCRIBE_TIMEOUT_MS = 5_000L
    private val PRE_LAUNCH_TAG = "SaveSyncRepository"
    val syncQueueState: StateFlow<SyncQueueState> = entityManager.syncQueueState

    fun setApi(api: RomMApi?) = apiClient.setApi(api)

    fun getApi(): RomMApi? = apiClient.getApi()

    fun setDeviceId(id: String?) = apiClient.setDeviceId(id)

    fun getDeviceId(): String? = apiClient.getDeviceId()

    fun setCapabilities(caps: RomMCapabilities) = apiClient.setCapabilities(caps)

    fun getCapabilities(): RomMCapabilities = apiClient.getCapabilities()

    suspend fun resolveEmulatorForGame(game: com.nendo.argosy.data.local.entity.GameEntity): String? =
        apiClient.resolveEmulatorForGame(game)

    suspend fun deleteServerSaves(saveIds: List<Long>): Boolean =
        apiClient.deleteServerSaves(saveIds)

    fun clearCompletedOperations() = entityManager.clearCompletedOperations()

    fun observeNewSavesCount(): Flow<Int> = entityManager.observeNewSavesCount()

    fun observePendingCount(): Flow<Int> = entityManager.observePendingCount()

    fun observeSaveCountsByPlatform(): Flow<Map<Long, Int>> =
        entityManager.observeSaveCountsByPlatform()

    fun observeSaveRows(ownerUserId: Long?): Flow<List<SaveSyncEntity>> =
        saveSyncDao.observeAll(ownerUserId)

    fun observeSaveCountsByDevice(ownerUserId: Long?): Flow<List<SaveCountByDevice>> =
        saveSyncDao.observeSaveCountsByDevice(ownerUserId)

    suspend fun clearDirtyFlags(gameId: Long) = entityManager.clearDirtyFlags(gameId)

    suspend fun discoverSavePathChecked(
        emulatorId: String,
        gameTitle: String,
        platformSlug: String,
        romPath: String? = null,
        cachedSaveId: String? = null,
        coreName: String? = null,
        emulatorPackage: String? = null,
        gameId: Long? = null
    ): com.nendo.argosy.data.sync.SaveLookup = apiClient.discoverSavePathChecked(
        emulatorId = emulatorId,
        gameTitle = gameTitle,
        platformSlug = platformSlug,
        romPath = romPath,
        cachedSaveId = cachedSaveId,
        coreName = coreName,
        emulatorPackage = emulatorPackage,
        gameId = gameId
    )

    suspend fun discoverSavePath(
        emulatorId: String,
        gameTitle: String,
        platformSlug: String,
        romPath: String? = null,
        cachedSaveId: String? = null,
        coreName: String? = null,
        emulatorPackage: String? = null,
        gameId: Long? = null
    ): String? = apiClient.discoverSavePath(
        emulatorId = emulatorId,
        gameTitle = gameTitle,
        platformSlug = platformSlug,
        romPath = romPath,
        cachedSaveId = cachedSaveId,
        coreName = coreName,
        emulatorPackage = emulatorPackage,
        gameId = gameId
    )

    suspend fun constructSavePath(
        emulatorId: String,
        gameTitle: String,
        platformSlug: String,
        romPath: String?,
        coreName: String? = null,
        cachedSaveId: String? = null,
        gameId: Long? = null,
        folderShaped: Boolean? = null,
        emulatorPackage: String? = null
    ): String? = apiClient.constructSavePath(
        emulatorId, gameTitle, platformSlug, romPath, coreName, cachedSaveId, gameId, folderShaped, emulatorPackage
    )

    suspend fun predictFolderSavePath(
        emulatorId: String,
        platformSlug: String,
        romPath: String?,
        gameId: Long,
        gameTitle: String,
        cachedSaveId: String? = null,
        emulatorPackage: String? = null
    ): String? = apiClient.predictFolderSavePath(
        emulatorId, platformSlug, romPath, gameId, gameTitle, cachedSaveId, emulatorPackage
    )

    suspend fun resolveCoreForGame(gameId: Long): String? =
        apiClient.resolveCoreForGame(gameId)

    suspend fun rekeySaveSyncToLocalEmulators(): Int =
        apiClient.rekeySaveSyncToLocalEmulators()

    suspend fun getSyncStatus(gameId: Long, emulatorId: String): SaveSyncEntity? =
        entityManager.getSyncStatus(gameId, emulatorId)

    suspend fun checkForAllServerUpdates(): List<SaveSyncEntity> =
        apiClient.checkForAllServerUpdates()

    suspend fun checkForServerUpdates(platformId: Long): List<SaveSyncEntity> =
        apiClient.checkForServerUpdates(platformId)

    suspend fun checkSavesForGame(gameId: Long, rommId: Long): List<RomMSave> {
        val saves = apiClient.checkSavesForGame(gameId, rommId)
        val api = apiClient.getApi()
        if (api != null && saves.any { it.slot?.startsWith("state_") == true }) {
            stateCacheManager.migrateStatesFromSaves(rommId, api, saves)
        }
        return saves.filter { it.slot?.startsWith("state_") != true }
    }

    private val uploadMutexes = ConcurrentHashMap<Pair<Long, String?>, Mutex>()

    suspend fun uploadSave(
        gameId: Long,
        emulatorId: String,
        channelName: String? = null,
        forceOverwrite: Boolean = false,
        isHardcore: Boolean = false,
        uploadedCacheId: Long? = null,
        savePath: String? = null
    ): SaveSyncResult = uploadMutexes.computeIfAbsent(gameId to channelName) { Mutex() }.withLock {
        apiClient.uploadSave(gameId, emulatorId, channelName, forceOverwrite, isHardcore, uploadedCacheId, savePath)
    }

    suspend fun approveHardcoreDowngrade(gameId: Long, emulatorId: String, channelName: String?): SaveSyncResult =
        snapshotRouter.get().approveHardcoreDowngrade(gameId, emulatorId, channelName)
            ?: SaveSyncResult.NotConfigured

    suspend fun uploadCacheEntry(
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        channelName: String,
        cacheFile: File,
        contentHash: String?,
        overwrite: Boolean = false,
        uploadedCacheId: Long? = null,
        ownerApi: AccountApi? = null,
        approveHardcoreDowngrade: Boolean = false
    ): SaveSyncResult =
        apiClient.uploadCacheEntry(
            gameId, rommId, emulatorId, channelName, cacheFile, contentHash, overwrite, uploadedCacheId, ownerApi,
            approveHardcoreDowngrade
        )

    suspend fun downloadSave(
        gameId: Long,
        emulatorId: String,
        channelName: String? = null,
        skipBackup: Boolean = false,
        knownServerSaveId: Long? = null,
        targetPath: String? = null
    ): SaveSyncResult = apiClient.downloadSave(gameId, emulatorId, channelName, skipBackup, knownServerSaveId, targetPath)

    suspend fun downloadToCache(serverSaveId: Long, gameId: Long, channelName: String?): Long? =
        apiClient.downloadToCache(serverSaveId, gameId, channelName)

    suspend fun downloadSaveAsChannel(
        gameId: Long,
        serverSaveId: Long,
        channelName: String,
        emulatorId: String?,
        skipDeviceId: Boolean = false
    ): Boolean = apiClient.downloadSaveAsChannel(gameId, serverSaveId, channelName, emulatorId, skipDeviceId)

    /**
     * Pulls one server save into the cache. [activate] true makes it the game's active save, as an
     * explicit restore intends; false files it as history only.
     */
    suspend fun downloadAndCacheSave(
        serverSaveId: Long,
        gameId: Long,
        channelName: String?,
        activate: Boolean
    ): Boolean = apiClient.downloadAndCacheSave(serverSaveId, gameId, channelName, activate)

    suspend fun queueUpload(
        gameId: Long,
        emulatorId: String,
        localPath: String,
        channelName: String? = null
    ) = orchestrator.queueUpload(gameId, emulatorId, localPath, channelName)

    suspend fun scanAndQueueLocalChanges(secureSaves: Boolean): Int = orchestrator.scanAndQueueLocalChanges(secureSaves)


    suspend fun downloadPendingServerSaves(): Int = orchestrator.downloadPendingServerSaves()

    suspend fun forceSaveCheck(): SaveSyncOrchestrator.ForceSaveCheckResult = orchestrator.forceSaveCheck()

    suspend fun updateSyncEntity(
        gameId: Long,
        emulatorId: String,
        localPath: String?,
        localUpdatedAt: Instant?
    ) = entityManager.updateSyncEntity(gameId, emulatorId, localPath, localUpdatedAt)

    suspend fun createOrUpdateSyncEntity(
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        localPath: String?,
        localUpdatedAt: Instant?,
        channelName: String? = null
    ): SaveSyncEntity = entityManager.createOrUpdateSyncEntity(gameId, rommId, emulatorId, localPath, localUpdatedAt, channelName)

    suspend fun markRestored(
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        channelName: String?,
        localPath: String,
        rommSaveId: Long?,
        serverTimestamp: Instant?,
        contentHash: String? = null
    ) = entityManager.markRestored(gameId, rommId, emulatorId, channelName, localPath, rommSaveId, serverTimestamp, contentHash)

    suspend fun preLaunchSyncForGame(
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        channelName: String?,
        secureSaves: Boolean
    ): PreLaunchSyncResult = withContext(Dispatchers.IO) {
        if (orchestrator.holdsTwinnedCard(gameId)) {
            Logger.warn(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId | two files on the card hold the same save; sync is off for this game | decision=LocalIsNewer")
            return@withContext PreLaunchSyncResult.LocalIsNewer
        }
        val syncChannel = snapshotRouter.get().launchChannel(gameId, channelName)
        val myDeviceId = apiClient.getDeviceId() ?: run {
            Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId | No deviceId (pre-4.7 server or sync disabled) | decision=NoConnection")
            return@withContext PreLaunchSyncResult.NoConnection
        }
        val effectiveChannel = SaveSyncApiClient.syncKeyOf(syncChannel)

        val ownerUserId = syncPreferencesRepository.getRommUserId()
        saveRecoveryGate.awaitSettled()
        val disk = orchestrator.checkDiskAgainstActive(gameId, emulatorId, syncChannel, secureSaves, ownerUserId)
        Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId channel=$effectiveChannel | disk=${disk::class.simpleName}")
        if (disk is SaveSyncOrchestrator.DiskCheck.Unreadable) {
            Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId | save folder unreadable; skipping sync decision | decision=LocalIsNewer")
            return@withContext PreLaunchSyncResult.LocalIsNewer
        }

        val existing = saveSyncDao.getByGameEmulatorAndChannel(
            gameId,
            emulatorId,
            effectiveChannel,
            ownerUserId
        )
        if (disk is SaveSyncOrchestrator.DiskCheck.Failed) {
            val localPath = existing?.localSavePath
            if (localPath == null) {
                Logger.warn(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId | active save could not be restored and no local path is known | decision=LocalIsNewer")
                return@withContext PreLaunchSyncResult.LocalIsNewer
            }
            Logger.warn(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId | active save could not be restored; asking how to launch | decision=LocalModified(restoreFailed)")
            return@withContext PreLaunchSyncResult.LocalModified(
                localSavePath = localPath,
                serverTimestamp = Instant.now(),
                channelName = effectiveChannel,
                serverSaveId = existing.rommSaveId,
                restoreFailed = true
            )
        }
        if (disk is SaveSyncOrchestrator.DiskCheck.Undecided) {
            Logger.info(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId channel=$effectiveChannel | save on disk needs the player's choice | decision=LocalModified")
            return@withContext PreLaunchSyncResult.LocalModified(
                localSavePath = disk.savePath,
                serverTimestamp = existing?.serverUpdatedAt ?: Instant.now(),
                channelName = effectiveChannel,
                serverSaveId = existing?.rommSaveId ?: saveCacheDao.getActive(gameId, ownerUserId)?.rommSaveId,
                hasTwoSaves = true,
                offersNewest = disk.unsentOnDisk
            )
        }
        if (existing?.userSelectedRestorePoint == true) {
            Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId channel=$effectiveChannel | userSelectedRestorePoint=true | decision=LocalIsNewer")
            return@withContext PreLaunchSyncResult.LocalIsNewer
        }

        val negotiates = strategySelector.current() is NegotiatorSaveSyncStrategy
        if (!negotiates) {
            newestNeedingWord(gameId, rommId, effectiveChannel, existing, ownerUserId)?.let { server ->
                Logger.info(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId channel=$effectiveChannel | newer save ${server.id} needs the player's choice | decision=LocalModified")
                return@withContext PreLaunchSyncResult.LocalModified(
                    localSavePath = existing?.localSavePath.orEmpty(),
                    serverTimestamp = SaveSyncApiClient.parseTimestamp(server.updatedAt),
                    channelName = effectiveChannel,
                    serverSaveId = server.id,
                    hasTwoSaves = true,
                    offersNewest = true
                )
            }
        }

        snapshotRouter.get().preLaunch(gameId, emulatorId, syncChannel)?.let { decision ->
            Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId | snapshot sync | decision=${decision::class.simpleName}")
            return@withContext decision
        }

        apiClient.flushPendingDeviceSync(gameId)

        val negotiator = strategySelector.current() as? NegotiatorSaveSyncStrategy
        if (negotiator != null) {
            return@withContext negotiatePreLaunch(negotiator, gameId, rommId, emulatorId, effectiveChannel, secureSaves, existing, ownerUserId)
        }

        val serverSaves = try {
            apiClient.checkSavesForGame(gameId, rommId)
                .filterNot { SaveSyncApiClient.isStateShapedSave(it) }
        } catch (e: Exception) {
            Logger.warn(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId | checkSavesForGame failed; decision=NoConnection", e)
            return@withContext PreLaunchSyncResult.NoConnection
        }

        val active = serverSaves
            .filter { save -> save.slot != null && SaveSyncApiClient.equalsNormalized(save.slot, effectiveChannel) }
            .maxByOrNull { SaveSyncApiClient.parseTimestamp(it.updatedAt) }
        val localDirty = SaveSlotClassifier.storedChannelsFor(effectiveChannel)
            .any { stored -> saveCacheDao.hasNeedingRemoteSync(gameId, stored) }

        if (active == null) {
            val decision = if (localDirty) PreLaunchSyncResult.LocalIsNewer else PreLaunchSyncResult.NoServerSave
            Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId channel=$effectiveChannel | no server save for slot | localDirty=$localDirty | decision=${decision::class.simpleName}")
            return@withContext decision
        }

        val ourSync = active.deviceSyncs?.firstOrNull { it.deviceId == myDeviceId }
        val serverHash = active.contentHash?.takeIf { apiClient.getCapabilities().trustsServerHash }
        val contentMatchesLastSync = serverHash != null &&
            existing?.lastUploadedHash != null &&
            serverHash == existing.lastUploadedHash
        val serverHasNewer = !contentMatchesLastSync && ourSync?.isCurrent != true

        val decision: PreLaunchSyncResult = when {
            !serverHasNewer -> PreLaunchSyncResult.LocalIsNewer
            !localDirty -> PreLaunchSyncResult.ServerIsNewer(
                serverTimestamp = SaveSyncApiClient.parseTimestamp(active.updatedAt),
                channelName = effectiveChannel,
                serverSaveId = active.id
            )
            else -> PreLaunchSyncResult.LocalModified(
                localSavePath = existing?.localSavePath ?: "",
                serverTimestamp = SaveSyncApiClient.parseTimestamp(active.updatedAt),
                channelName = effectiveChannel,
                serverSaveId = active.id,
                offersNewest = true
            )
        }

        Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId channel=$effectiveChannel | serverIsCurrent=${ourSync?.isCurrent == true} contentMatchesLastSync=$contentMatchesLastSync serverHasNewer=$serverHasNewer localDirty=$localDirty | decision=${decision::class.simpleName} serverSaveId=${active.id}")
        decision
    }

    private suspend fun negotiatePreLaunch(
        negotiator: NegotiatorSaveSyncStrategy,
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        slot: String,
        secureSaves: Boolean,
        existing: SaveSyncEntity?,
        ownerUserId: Long?
    ): PreLaunchSyncResult {
        val inventory = negotiateInventory.build(secureSaves, gameId)
        val plan = negotiator.planForGame(inventory, rommId) ?: run {
            Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId slot=$slot | negotiate unavailable | decision=NoConnection")
            return PreLaunchSyncResult.NoConnection
        }
        val op = plan.operations.firstOrNull { SaveSyncApiClient.syncKeyOf(it.slot) == slot }
        val serverTimestamp = op?.serverUpdatedAt?.let { SaveSyncApiClient.parseTimestamp(it) } ?: Instant.now()
        val flaggedConflict = existing?.syncStatus == SaveSyncEntity.STATUS_CONFLICT
        val replaces = op?.action == ReconcileAction.DOWNLOAD || op?.action == ReconcileAction.CONFLICT
        if (replaces && op?.saveId?.let { syncPreferencesRepository.isServerSaveDeclined(gameId, it) } == true) {
            existing?.localSavePath?.let { orchestrator.queueUpload(gameId, emulatorId, it, slot) }
            Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId slot=$slot | the player already kept this device's save over ${op.saveId} | decision=LocalIsNewer")
            return PreLaunchSyncResult.LocalIsNewer
        }
        val distrusted = op?.action == ReconcileAction.DOWNLOAD && existing?.localSavePath != null &&
            op.saveId?.let { apiClient.distrustsServerSave(it, saveCacheDao.getActive(gameId, ownerUserId)?.rommSaveId) } == true
        val decision = when (op?.action) {
            ReconcileAction.DOWNLOAD -> if (flaggedConflict || distrusted || holdsUnsentProgress(gameId, slot, existing, ownerUserId)) {
                PreLaunchSyncResult.LocalModified(
                    localSavePath = existing?.localSavePath.orEmpty(),
                    serverTimestamp = serverTimestamp,
                    channelName = slot,
                    serverSaveId = op.saveId,
                    hasTwoSaves = distrusted,
                    offersNewest = !distrusted
                )
            } else {
                PreLaunchSyncResult.ServerIsNewer(serverTimestamp, slot, op.saveId)
            }
            ReconcileAction.CONFLICT -> PreLaunchSyncResult.LocalModified(
                localSavePath = existing?.localSavePath.orEmpty(),
                serverTimestamp = serverTimestamp,
                channelName = slot,
                serverSaveId = op.saveId,
                offersNewest = true
            )
            ReconcileAction.UPLOAD -> {
                existing?.localSavePath?.let { orchestrator.queueUpload(gameId, emulatorId, it, slot) }
                PreLaunchSyncResult.LocalIsNewer
            }
            ReconcileAction.NO_OP, null -> PreLaunchSyncResult.LocalIsNewer
        }
        Logger.debug(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=$gameId slot=$slot | negotiate session=${plan.sessionId} action=${op?.action} reason=${op?.reason} saveId=${op?.saveId} | decision=${decision::class.simpleName}")
        return decision
    }

    private suspend fun newestNeedingWord(
        gameId: Long,
        rommId: Long,
        slot: String,
        existing: SaveSyncEntity?,
        ownerUserId: Long?
    ): com.nendo.argosy.data.remote.romm.RomMSave? {
        if (!com.nendo.argosy.platform.PlatformFeatures.asksBeforeReplacingSaves || existing?.localSavePath == null) return null
        val own = saveCacheDao.getActive(gameId, ownerUserId)?.rommSaveId
        val newest = runCatching { apiClient.checkSavesForGame(gameId, rommId) }.getOrDefault(emptyList())
            .filter { it.slot != null && SaveSyncApiClient.equalsNormalized(it.slot, slot) && !SaveSyncApiClient.isStateShapedSave(it) }
            .maxByOrNull { SaveSyncApiClient.parseTimestamp(it.updatedAt) }
            ?: return null
        if (newest.id == own || newest.contentHash != null && newest.contentHash == existing.lastUploadedHash) return null
        if (syncPreferencesRepository.isServerSaveDeclined(gameId, newest.id)) return null
        return newest.takeIf { holdsUnsentProgress(gameId, slot, existing, ownerUserId) || apiClient.distrustsServerSave(it.id, own) }
    }

    /**
     * Puts the copy this device kept of server save [serverSaveId] at [localSavePath] and makes it the
     * active version. False when there is none, for instance because it was never downloaded.
     */
    suspend fun useKeptCopy(
        game: com.nendo.argosy.data.local.entity.GameEntity,
        emulatorId: String,
        channelName: String?,
        localSavePath: String,
        serverSaveId: Long
    ): Boolean {
        val rommId = game.rommId ?: return false
        val owner = syncPreferencesRepository.getRommUserId()
        val kept = saveCacheDao.getAllByServerSave(game.id, owner, serverSaveId)
            .firstOrNull { !it.isRollback && orchestrator.canPlace(it) } ?: return false
        if (!orchestrator.placeVersion(game, emulatorId, kept, localSavePath)) return false
        saveCacheDao.setActiveRow(game.id, owner, kept.id)
        val row = entityManager.createOrUpdateSyncEntity(game.id, rommId, emulatorId, localSavePath, null, channelName)
        saveSyncDao.getByGameEmulatorAndChannel(game.id, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), row.ownerUserId)?.let {
            saveSyncDao.upsert(
                it.copy(
                    rommSaveId = serverSaveId,
                    serverUpdatedAt = kept.cachedAt,
                    localUpdatedAt = Instant.now(),
                    lastSyncedAt = Instant.now(),
                    localContentHash = kept.contentHash,
                    syncStatus = SaveSyncEntity.STATUS_SYNCED
                )
            )
        }
        return true
    }

    /**
     * The player chose server save [serverSaveId]. When the server lost it, or this device uploaded
     * another one since, the chosen one is uploaded again, so that neither comes back at the next sync.
     * A newer save from another device is left to the usual rules. The server is told when this device
     * now holds its newest save, or it would refuse what is played on from it.
     */
    suspend fun makeChosenNewest(gameId: Long, rommId: Long, emulatorId: String, channelName: String?, localSavePath: String, serverSaveId: Long) {
        if (!asksBeforeReplacing) return
        val slot = SaveSyncApiClient.syncKeyOf(channelName)
        val newest = runCatching { apiClient.checkSavesForGame(gameId, rommId) }
            .onFailure {
                orchestrator.queueUpload(gameId, emulatorId, localSavePath, slot)
                apiClient.confirmOrQueueDeviceSync(gameId, serverSaveId)
                return
            }
            .getOrNull()
            ?.filter { it.slot != null && SaveSyncApiClient.equalsNormalized(it.slot, slot) && !SaveSyncApiClient.isStateShapedSave(it) }
            ?.maxByOrNull { SaveSyncApiClient.parseTimestamp(it.updatedAt) }
        if (newest?.id == serverSaveId) {
            apiClient.confirmOrQueueDeviceSync(gameId, serverSaveId)
            return
        }
        if (newest != null && newest.originDeviceId != apiClient.getDeviceId()) return
        newest?.let { syncPreferencesRepository.declineServerSave(gameId, it.id) }
        if (uploadSave(gameId, emulatorId, channelName, forceOverwrite = true, savePath = localSavePath) !is SaveSyncResult.Success) {
            orchestrator.queueUpload(gameId, emulatorId, localSavePath, slot)
        }
    }

    /**
     * The player settled on the save at [usedPath], which the emulator keeps outside the folder sync
     * resolves. That folder gets the same save, so its old one is not taken for progress later.
     */
    suspend fun alignCoreFolder(game: com.nendo.argosy.data.local.entity.GameEntity, emulatorId: String, usedPath: String) {
        if (!asksBeforeReplacing) return
        val resolved = (orchestrator.lookupSystemSave(game, emulatorId) as? com.nendo.argosy.data.sync.SaveLookup.Found)?.path ?: return
        val active = saveCacheDao.getActive(game.id, syncPreferencesRepository.getRommUserId()) ?: return
        if (resolved == usedPath || active.emulatorId != emulatorId) return
        if (!orchestrator.replaceDisk(game, emulatorId, active, resolved, locksUnsent = true)) {
            Logger.warn(PRE_LAUNCH_TAG, "[SaveSync] gameId=${game.id} | could not bring $resolved in line with $usedPath")
        }
    }

    /**
     * Places [version] at [localSavePath]; what was there is backed up and returns if that fails.
     */
    suspend fun placeVersion(
        game: com.nendo.argosy.data.local.entity.GameEntity,
        emulatorId: String,
        version: com.nendo.argosy.data.local.entity.SaveCacheEntity,
        localSavePath: String
    ): Boolean = orchestrator.placeVersion(game, emulatorId, version, localSavePath)

    sealed interface KeptLocalUpload {
        data object Uploaded : KeptLocalUpload
        data object Queued : KeptLocalUpload
        data object NotSent : KeptLocalUpload
        data class NewerOnServer(val save: RomMSave) : KeptLocalUpload
    }

    /**
     * Uploads the save at [localSavePath] that the player kept over [shownServerSaveId]. A newer save
     * from another device that the question did not show is never replaced: it comes back as
     * [KeptLocalUpload.NewerOnServer] and nothing changes. Without RomM the save is queued, and the
     * queue replaces RomM's newest save only when the player passed it over.
     */
    suspend fun uploadKeptLocal(
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        channelName: String?,
        localSavePath: String,
        uploadPath: String?,
        shownServerSaveId: Long?
    ): KeptLocalUpload {
        if (!asksBeforeReplacing) {
            val sent = uploadSave(gameId, emulatorId, channelName, forceOverwrite = true, savePath = uploadPath) is SaveSyncResult.Success
            settleKeptLocal(gameId, emulatorId, channelName, shownServerSaveId)
            return if (sent) KeptLocalUpload.Uploaded else KeptLocalUpload.NotSent
        }
        return sendKeptLocal(gameId, rommId, emulatorId, channelName, localSavePath, uploadPath, shownServerSaveId)
    }

    private suspend fun sendKeptLocal(
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        channelName: String?,
        localSavePath: String,
        uploadPath: String?,
        shownServerSaveId: Long?
    ): KeptLocalUpload {
        val slot = SaveSyncApiClient.syncKeyOf(channelName)
        val newest = newestInSlot(gameId, rommId, slot)
        newest.getOrNull()?.takeIf { unshown(gameId, it, shownServerSaveId) }?.let { return KeptLocalUpload.NewerOnServer(it) }
        settleKeptLocal(gameId, emulatorId, channelName, shownServerSaveId)
        if (newest.isSuccess &&
            uploadSave(gameId, emulatorId, channelName, forceOverwrite = true, savePath = uploadPath) is SaveSyncResult.Success
        ) {
            takeBackWaiting(gameId, slot)
            return KeptLocalUpload.Uploaded
        }
        orchestrator.queueUpload(gameId, emulatorId, localSavePath, slot)
        stopUploadingOlderVersions(gameId, slot)
        return KeptLocalUpload.Queued
    }

    suspend fun holdsTwinnedCard(gameId: Long): Boolean = orchestrator.holdsTwinnedCard(gameId)

    suspend fun holdsBackSync(gameId: Long): Boolean = orchestrator.holdsBackSync(gameId)

    suspend fun twinnedCard(gameId: Long): com.nendo.argosy.data.sync.platform.TwinnedCard? = orchestrator.twinnedCard(gameId)

    /**
     * Locks the slot's versions still waiting to upload and takes them off the upload list, after the
     * player kept this device's save.
     */
    suspend fun stopUploadingOlderVersions(gameId: Long, channelName: String?) {
        if (!asksBeforeReplacing) return
        val owner = syncPreferencesRepository.getRommUserId()
        SaveSlotClassifier.storedChannelsFor(channelName).forEach { saveCacheDao.lockInsteadOfUploading(gameId, owner, it) }
    }

    /**
     * Takes back what waited to upload in this slot, after an answer whose own save has reached RomM
     * or needs no upload. The versions stay in the cache, locked. Called inside
     * [com.nendo.argosy.data.sync.SaveSendGate.answer].
     */
    suspend fun takeBackWaiting(gameId: Long, channelName: String?) {
        if (!asksBeforeReplacing) return
        orchestrator.dropSupersededUploads(gameId, channelName)
        stopUploadingOlderVersions(gameId, channelName)
    }

    /**
     * [takeBackWaiting] after the player put version [restoredCacheId] on disk: that version's own
     * upload, when it has yet to go out, stays.
     */
    suspend fun takeBackAllBut(gameId: Long, channelName: String?, restoredCacheId: Long) {
        if (!asksBeforeReplacing) return
        orchestrator.dropSupersededUploads(gameId, channelName, restoredCacheId)
        val owner = syncPreferencesRepository.getRommUserId()
        SaveSlotClassifier.storedChannelsFor(channelName).forEach { saveCacheDao.lockInsteadOfUploading(gameId, owner, it, restoredCacheId) }
    }

    /**
     * RomM's newest save in this slot when this device uploaded it after [shownAt], the time of the
     * save the question showed for this device, and the question did not offer it. With [shownPath]
     * the save there counts as shown, and so does every version kept before it.
     */
    suspend fun ownUploadUnshown(
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        channelName: String?,
        shownServerSaveId: Long?,
        shownAt: Instant?,
        shownPath: String? = null
    ): RomMSave? {
        if (!asksBeforeReplacing) return null
        val thisDevice = apiClient.getDeviceId() ?: return null
        val newest = newestInSlot(gameId, rommId, SaveSyncApiClient.syncKeyOf(channelName)).getOrNull() ?: return null
        if (newest.id == shownServerSaveId || newest.originDeviceId != thisDevice) return null
        if (syncPreferencesRepository.isServerSaveDeclined(gameId, newest.id)) return null
        if (shownAt != null && !SaveSyncApiClient.parseTimestamp(newest.updatedAt).isAfter(shownAt)) return null
        return newest.takeUnless { shownPath != null && orchestrator.isNoNewerThan(it, gameId, emulatorId, shownPath) }
    }

    /**
     * Takes back what waited to upload in this slot, after the player chose the server's save and it
     * is in place. The versions stay in the cache, locked. With [emulatorId], an upload that had
     * already reached RomM does not stay its newest save; without [serverSaveId] the chosen save is
     * the one the sync record names.
     */
    suspend fun settleChosenServer(gameId: Long, channelName: String?, emulatorId: String? = null, serverSaveId: Long? = null) {
        if (!asksBeforeReplacing) return
        takeBackWaiting(gameId, channelName)
        if (emulatorId == null) return
        val row = saveSyncDao.getByGameEmulatorAndChannel(
            gameId, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), syncPreferencesRepository.getRommUserId()
        ) ?: return
        val placedAt = row.localSavePath ?: return
        makeChosenNewest(gameId, row.rommId, emulatorId, channelName, placedAt, serverSaveId ?: row.rommSaveId ?: return)
    }

    /**
     * [choice] offering RomM's newest save instead, when another device made it, it is not the one
     * [choice] offers and the player has not passed it over. Before the first answer only a question
     * about unsent changes ([SyncProgress.LocalModified.offersNewest]) changes; after the player kept
     * this device's save, [afterKeepingLocal], any question does. [choice] itself in every other
     * case, also when RomM cannot be reached.
     */
    suspend fun offeringNewest(
        rommId: Long,
        choice: SyncProgress.LocalModified,
        afterKeepingLocal: Boolean = false
    ): SyncProgress.LocalModified {
        if (!asksBeforeReplacing || choice.restoreFailed || choice.snapshotConflict) return choice
        if (!afterKeepingLocal && !choice.offersNewest) return choice
        val newer = newestInSlot(choice.gameId, rommId, SaveSyncApiClient.syncKeyOf(choice.channelName)).getOrNull()
            ?.takeIf { unshown(choice.gameId, it, choice.serverSaveId) } ?: return choice
        val asked = PreLaunchSyncResult.LocalModified(
            localSavePath = choice.localSavePath,
            serverTimestamp = SaveSyncApiClient.parseTimestamp(newer.updatedAt),
            channelName = choice.channelName,
            serverSaveId = newer.id,
            hasTwoSaves = choice.hasTwoSaves
        )
        val described = describeChoice(choice.gameId, asked)
        Logger.info(PRE_LAUNCH_TAG, "[SaveSync] PRE_LAUNCH gameId=${choice.gameId} | RomM has a newer save ${newer.id} than the offered ${choice.serverSaveId}; offering it")
        return choice.copy(serverSaveId = newer.id, localSave = described?.first ?: choice.localSave, otherSave = described?.second)
    }

    /**
     * RomM's newest save in [channelName]'s slot when another device made it after [shownServerSaveId]
     * and the player has not passed it over; null when there is none or RomM cannot be reached.
     */
    suspend fun newerUnshown(gameId: Long, rommId: Long, channelName: String?, shownServerSaveId: Long?): RomMSave? {
        if (!asksBeforeReplacing) return null
        return newestInSlot(gameId, rommId, SaveSyncApiClient.syncKeyOf(channelName)).getOrNull()
            ?.takeIf { unshown(gameId, it, shownServerSaveId) }
    }

    /**
     * True when RomM's newest save in [channelName]'s slot is one the player passed over for this
     * device's save.
     */
    suspend fun newestWasPassedOver(gameId: Long, rommId: Long, channelName: String?): Boolean =
        asksBeforeReplacing && newestInSlot(gameId, rommId, SaveSyncApiClient.syncKeyOf(channelName)).getOrNull()
            ?.let { syncPreferencesRepository.isServerSaveDeclined(gameId, it.id) } == true

    private suspend fun newestInSlot(gameId: Long, rommId: Long, slot: String): Result<RomMSave?> {
        val saves = try {
            kotlinx.coroutines.withTimeoutOrNull(DESCRIBE_TIMEOUT_MS) { apiClient.checkSavesForGame(gameId, rommId) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        } ?: return Result.failure(IllegalStateException("RomM did not answer"))
        return Result.success(
            saves.filter { it.slot != null && SaveSyncApiClient.equalsNormalized(it.slot, slot) && !SaveSyncApiClient.isStateShapedSave(it) }
                .maxByOrNull { SaveSyncApiClient.parseTimestamp(it.updatedAt) }
        )
    }

    private suspend fun unshown(gameId: Long, newest: RomMSave, shownServerSaveId: Long?): Boolean =
        newest.id != shownServerSaveId &&
            newest.originDeviceId != apiClient.getDeviceId() &&
            !syncPreferencesRepository.isServerSaveDeclined(gameId, newest.id)

    /**
     * Puts the save that hashed to [hashBefore] back after its replacement failed.
     */
    suspend fun putBack(game: com.nendo.argosy.data.local.entity.GameEntity, emulatorId: String, path: String, hashBefore: String): Boolean =
        orchestrator.putBack(game, emulatorId, path, hashBefore)

    suspend fun asksAboutMovedSave(gameId: Long, emulatorId: String, channelName: String?): Boolean =
        orchestrator.asksAboutMovedSave(gameId, emulatorId, channelName)

    /**
     * The save the player chose could not be put in place: the choice stays open and nothing else
     * changes. An upload that lands afterwards leaves it open.
     */
    suspend fun keepChoiceOpen(
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        channelName: String?,
        localSavePath: String,
        serverSaveId: Long?
    ) = com.nendo.argosy.data.sync.SaveSendGate.onQuestion(gameId) {
        val row = entityManager.createOrUpdateSyncEntity(gameId, rommId, emulatorId, localSavePath, null, channelName)
        saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), row.ownerUserId)
            ?.let { saveSyncDao.upsert(it.copy(rommSaveId = serverSaveId, syncStatus = SaveSyncEntity.STATUS_CONFLICT)) }
        Unit
    }

    /**
     * The player kept this device's save: the question does not return for the same two saves, even
     * while the upload has yet to succeed.
     */
    suspend fun settleKeptLocal(gameId: Long, emulatorId: String, channelName: String?, declinedServerSaveId: Long?) {
        declinedServerSaveId?.let { syncPreferencesRepository.declineServerSave(gameId, it) }
        val owner = syncPreferencesRepository.getRommUserId()
        saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), owner)
            ?.takeIf { it.syncStatus == SaveSyncEntity.STATUS_CONFLICT }
            ?.let { saveSyncDao.upsert(it.copy(syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD)) }
    }

    private suspend fun holdsUnsentProgress(
        gameId: Long,
        slot: String,
        existing: SaveSyncEntity?,
        ownerUserId: Long?
    ): Boolean {
        val active = saveCacheDao.getActive(gameId, ownerUserId)?.takeIf { SaveSyncApiClient.syncKeyOf(it.channelName) == slot }
            ?: return false
        return active.rommSaveId == null && active.contentHash != existing?.lastUploadedHash
    }

    /**
     * The two saves behind a [PreLaunchSyncResult.LocalModified], the one on this device first, or
     * null where the launch does not describe them.
     */
    suspend fun describeChoice(gameId: Long, choice: PreLaunchSyncResult.LocalModified): Pair<SaveChoiceDetails, SaveChoiceDetails>? =
        withContext(Dispatchers.IO) {
            if (!asksBeforeReplacing || choice.restoreFailed) return@withContext null
            val file = java.io.File(choice.localSavePath).takeIf { it.exists() } ?: return@withContext null
            val files = file.walkTopDown().filter { it.isFile }.toList()
            val local = SaveChoiceDetails(
                savedAt = Instant.ofEpochMilli(files.maxOfOrNull { it.lastModified() } ?: file.lastModified()),
                sizeBytes = files.sumOf { it.length() },
                isFromThisDevice = true
            )
            val other = choice.serverSaveId?.let { id ->
                kotlinx.coroutines.withTimeoutOrNull(DESCRIBE_TIMEOUT_MS) { apiClient.describeServerSave(id) }
                    ?: saveCacheDao.getAllByServerSave(gameId, syncPreferencesRepository.getRommUserId(), id).firstOrNull { !it.isRollback }
                        ?.let { SaveChoiceDetails(savedAt = it.cachedAt, sizeBytes = it.saveSize) }
            }
            other?.let { local to it }
        }

    suspend fun markUserSelectedRestorePoint(gameId: Long, emulatorId: String, channelName: String?) =
        entityManager.markUserSelectedRestorePoint(gameId, emulatorId, channelName)

    suspend fun clearUserSelectedRestorePointForGame(gameId: Long) =
        entityManager.clearUserSelectedRestorePointForGame(gameId)

    suspend fun checkForConflict(
        gameId: Long,
        emulatorId: String,
        channelName: String?
    ): ConflictInfo? = conflictResolver.checkForConflict(gameId, emulatorId, channelName)
        ?.takeUnless { info -> info.serverSaveId?.let { syncPreferencesRepository.isServerSaveDeclined(gameId, it) } == true }


    suspend fun analyzeChannel(
        gameId: Long,
        emulatorId: String,
        channelName: String?
    ): SyncAnalysis = conflictResolver.analyzeChannel(gameId, emulatorId, channelName)

    suspend fun forceSyncChannel(
        gameId: Long,
        emulatorId: String,
        channelName: String?
    ): ForceSyncResult = withContext(Dispatchers.IO) {
        if (orchestrator.holdsTwinnedCard(gameId)) return@withContext ForceSyncResult.TwoFilesOnCard
        val question = orchestrator.openQuestion(gameId, emulatorId, channelName)
        val analysis = conflictResolver.analyzeChannel(gameId, emulatorId, channelName)
        if (question != null && analysis != SyncAnalysis.NoConnection) {
            if (question.asksAtLaunch) return@withContext ForceSyncResult.OpenQuestion
            val described = try {
                conflictResolver.describeQuestion(gameId, channelName, question)
            } catch (e: SaveInventoryUnavailableException) {
                Logger.warn(PRE_LAUNCH_TAG, "[SaveSync] FORCE_SYNC gameId=$gameId | RomM did not answer while a save question is open; nothing transferred", e)
                return@withContext ForceSyncResult.NotConnected
            }
            described?.let { return@withContext askAndApply(it, question, emulatorId) }
        }
        when (analysis) {
            SyncAnalysis.NoConnection -> ForceSyncResult.NotConnected
            SyncAnalysis.NoLocalSave,
            SyncAnalysis.NoServerSave -> ForceSyncResult.Error("Nothing to sync")
            SyncAnalysis.InSync -> ForceSyncResult.AlreadyInSync
            is SyncAnalysis.LocalNewer -> whenNothingIsSending(gameId) {
                uploadAndMap(gameId, emulatorId, channelName, forceOverwrite = true)
                    .also { if (it is ForceSyncResult.Uploaded) takeBackWaiting(gameId, channelName) }
            }
            is SyncAnalysis.ServerNewer -> whenNothingIsSending(gameId) {
                downloadAndMap(gameId, emulatorId, analysis.channelName, analysis.serverSaveId)
            }
            is SyncAnalysis.Conflict -> resolveConflictAndApply(analysis.info, emulatorId)
        }
    }

    private suspend fun whenNothingIsSending(gameId: Long, block: suspend () -> ForceSyncResult): ForceSyncResult =
        when (val outcome = com.nendo.argosy.data.sync.SaveSendGate.answer(gameId, block = block)) {
            is com.nendo.argosy.data.sync.Gated.Done -> outcome.value
            com.nendo.argosy.data.sync.Gated.Busy -> ForceSyncResult.StillSending
        }

    private suspend fun answering(info: ConflictInfo, emulatorId: String, block: suspend () -> ForceSyncResult): ForceSyncResult =
        whenNothingIsSending(info.gameId, block).also { if (it == ForceSyncResult.StillSending) stayOpen(info, emulatorId) }

    private suspend fun stayOpen(info: ConflictInfo, emulatorId: String) {
        if (!asksBeforeReplacing) return
        val row = saveSyncDao.getByGameEmulatorAndChannel(
            info.gameId, emulatorId, SaveSyncApiClient.syncKeyOf(info.channelName), syncPreferencesRepository.getRommUserId()
        ) ?: return
        val savePath = row.localSavePath ?: return
        keepChoiceOpen(info.gameId, row.rommId, emulatorId, info.channelName, savePath, info.serverSaveId ?: row.rommSaveId)
    }

    private suspend fun uploadAndMap(
        gameId: Long,
        emulatorId: String,
        channelName: String?,
        forceOverwrite: Boolean
    ): ForceSyncResult = when (val result = apiClient.uploadSave(gameId, emulatorId, channelName, forceOverwrite)) {
        is SaveSyncResult.Success -> ForceSyncResult.Uploaded(result.rommSaveId)
        is SaveSyncResult.Conflict -> ForceSyncResult.Error("Server changed during sync - try again")
        is SaveSyncResult.Error -> ForceSyncResult.Error(result.message)
        is SaveSyncResult.NeedsHardcoreResolution -> ForceSyncResult.Error("Hardcore save requires resolution")
        SaveSyncResult.NoSaveFound -> ForceSyncResult.Error("No local save to upload")
        SaveSyncResult.NotConfigured -> ForceSyncResult.Error("Save sync not configured")
    }

    private suspend fun downloadAndMap(
        gameId: Long,
        emulatorId: String,
        channelName: String?,
        knownServerSaveId: Long? = null
    ): ForceSyncResult = when (val result = apiClient.downloadSave(gameId, emulatorId, channelName, knownServerSaveId = knownServerSaveId)) {
        is SaveSyncResult.Success -> ForceSyncResult.Downloaded(channelName)
        is SaveSyncResult.NeedsHardcoreResolution -> ForceSyncResult.Error("Hardcore save requires resolution")
        is SaveSyncResult.Error -> ForceSyncResult.Error(result.message)
        is SaveSyncResult.Conflict -> ForceSyncResult.Error("Conflict during download")
        SaveSyncResult.NoSaveFound -> ForceSyncResult.Error("Nothing to download")
        SaveSyncResult.NotConfigured -> ForceSyncResult.Error("Save sync not configured")
    }

    private suspend fun ownUploadUnshown(info: ConflictInfo, emulatorId: String): RomMSave? {
        val rommId = orchestrator.rommIdOf(info.gameId) ?: return null
        return ownUploadUnshown(info.gameId, rommId, emulatorId, info.channelName, info.serverSaveId, info.localTimestamp)
    }

    private suspend fun useServerSave(info: ConflictInfo, emulatorId: String): ServerChoice {
        val sent = com.nendo.argosy.data.sync.SaveSendGate.answer(info.gameId) {
            ownUploadUnshown(info, emulatorId)
                ?.let { ServerChoice.AskAgain(info.copy(localTimestamp = SaveSyncApiClient.parseTimestamp(it.updatedAt))) }
                ?: ServerChoice.Settled(downloadChosen(info, emulatorId))
        }
        if (sent is com.nendo.argosy.data.sync.Gated.Done) return sent.value
        stayOpen(info, emulatorId)
        return ServerChoice.Settled(ForceSyncResult.StillSending)
    }

    private sealed interface ServerChoice {
        data class Settled(val result: ForceSyncResult) : ServerChoice
        data class AskAgain(val info: ConflictInfo) : ServerChoice
    }

    private suspend fun downloadChosen(info: ConflictInfo, emulatorId: String): ForceSyncResult =
        downloadAndMap(info.gameId, emulatorId, info.channelName, info.serverSaveId)
            .also { if (it is ForceSyncResult.Downloaded) settleChosenServer(info.gameId, info.channelName, emulatorId, info.serverSaveId) }

    private suspend fun askAndApply(
        first: ConflictInfo,
        question: SaveSyncOrchestrator.OpenSaveQuestion,
        emulatorId: String
    ): ForceSyncResult {
        var info = first
        while (true) {
            syncQueueManager.addConflict(info)
            when (syncQueueManager.awaitResolution(info.gameId)) {
                ConflictResolution.SKIP -> return ForceSyncResult.SkippedByUser
                ConflictResolution.KEEP_SERVER -> when (val chosen = useServerSave(info, emulatorId)) {
                    is ServerChoice.Settled -> return chosen.result
                    is ServerChoice.AskAgain -> {
                        info = chosen.info
                        continue
                    }
                }
                ConflictResolution.KEEP_LOCAL -> Unit
            }
            val sent = com.nendo.argosy.data.sync.SaveSendGate.answer(info.gameId) {
                uploadKeptLocal(
                    gameId = info.gameId,
                    rommId = question.rommId,
                    emulatorId = emulatorId,
                    channelName = info.channelName,
                    localSavePath = question.savePath,
                    uploadPath = question.savePath,
                    shownServerSaveId = info.serverSaveId
                )
            }
            if (sent !is com.nendo.argosy.data.sync.Gated.Done) {
                stayOpen(info, emulatorId)
                return ForceSyncResult.StillSending
            }
            when (val kept = sent.value) {
                KeptLocalUpload.Uploaded -> return ForceSyncResult.Uploaded(null)
                KeptLocalUpload.Queued, KeptLocalUpload.NotSent -> return ForceSyncResult.NotConnected
                is KeptLocalUpload.NewerOnServer -> info = info.copy(
                    serverSaveId = kept.save.id,
                    serverTimestamp = SaveSyncApiClient.parseTimestamp(kept.save.updatedAt)
                )
            }
        }
    }

    private suspend fun resolveConflictAndApply(
        info: ConflictInfo,
        emulatorId: String
    ): ForceSyncResult {
        syncQueueManager.addConflict(info)
        return when (syncQueueManager.awaitResolution(info.gameId)) {
            ConflictResolution.KEEP_LOCAL -> answering(info, emulatorId) {
                uploadAndMap(info.gameId, emulatorId, info.channelName, forceOverwrite = true)
                    .also { if (it is ForceSyncResult.Uploaded) takeBackWaiting(info.gameId, info.channelName) }
            }
            ConflictResolution.KEEP_SERVER -> when (val chosen = useServerSave(info, emulatorId)) {
                is ServerChoice.Settled -> chosen.result
                is ServerChoice.AskAgain -> resolveConflictAndApply(chosen.info, emulatorId)
            }
            ConflictResolution.SKIP -> ForceSyncResult.SkippedByUser
        }
    }

    suspend fun resolveHardcoreConflict(
        resolution: SaveSyncResult.NeedsHardcoreResolution,
        choice: HardcoreResolutionChoice
    ): SaveSyncResult = conflictResolver.resolveHardcoreConflict(resolution, choice)

    suspend fun syncSavesForNewDownload(gameId: Long, rommId: Long, emulatorId: String) =
        orchestrator.syncSavesForNewDownload(gameId, rommId, emulatorId)

    suspend fun clearSaveAtPath(targetPath: String): Boolean =
        apiClient.clearSaveAtPath(targetPath)

    suspend fun clearSavesForTitle(
        targetPath: String,
        platformSlug: String,
        titleId: String?
    ): Boolean = apiClient.clearSavesForTitle(targetPath, platformSlug, titleId)

    suspend fun clearSavesBeforeRestore(
        targetPath: String,
        platformSlug: String,
        titleId: String?,
        archiveRoots: Set<String>?
    ): Boolean = apiClient.clearSavesBeforeRestore(targetPath, platformSlug, titleId, archiveRoots)

    suspend fun flushPendingDeviceSync(gameId: Long) =
        apiClient.flushPendingDeviceSync(gameId)

    suspend fun confirmOrQueueDeviceSync(gameId: Long, saveId: Long) =
        apiClient.confirmOrQueueDeviceSync(gameId, saveId)
}

