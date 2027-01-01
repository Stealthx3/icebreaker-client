package com.nendo.argosy.data.repository

import com.nendo.argosy.data.emulator.SavePathRegistry
import com.nendo.argosy.data.sync.movedAndDiffers
import com.nendo.argosy.data.sync.putBack
import com.nendo.argosy.data.emulator.EmulatorResolver
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.getByIdsChunked
import com.nendo.argosy.data.local.dao.resolved
import com.nendo.argosy.data.local.dao.PendingSyncQueueDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.PendingSyncQueueEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.local.entity.SyncPriority
import com.nendo.argosy.data.local.entity.SyncType
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.preferences.UserPreferencesRepository
import com.nendo.argosy.data.sync.SaveAccessNotices
import com.nendo.argosy.data.sync.SaveClaim
import com.nendo.argosy.data.sync.SaveFilePayload
import com.nendo.argosy.data.sync.Gated
import com.nendo.argosy.data.sync.SaveLookup
import com.nendo.argosy.data.sync.SaveSendGate
import com.nendo.argosy.data.sync.SaveOwnershipTracker
import com.nendo.argosy.data.sync.SyncPayloadCodec
import com.nendo.argosy.data.sync.SavePathResolver
import com.nendo.argosy.data.sync.SyncDirection
import com.nendo.argosy.data.sync.platform.PlatformSaveHandlerRegistry
import com.nendo.argosy.data.sync.SyncOperation
import com.nendo.argosy.data.sync.SyncQueueManager
import com.nendo.argosy.data.sync.SyncStatus
import com.nendo.argosy.util.FileNames
import com.nendo.argosy.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SaveSyncOrchestrator @Inject constructor(
    private val saveSyncDao: SaveSyncDao,
    private val saveCacheDao: SaveCacheDao,
    private val saveCacheManager: dagger.Lazy<SaveCacheManager>,
    private val activeSaveRepository: ActiveSaveRepository,
    private val serverSaveGate: ServerSaveGate,
    private val pendingSyncQueueDao: PendingSyncQueueDao,
    private val gameDao: GameDao,
    private val emulatorResolver: EmulatorResolver,
    private val savePathResolver: SavePathResolver,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val syncPreferencesRepository: SyncPreferencesRepository,
    private val syncQueueManager: SyncQueueManager,
    private val apiClient: dagger.Lazy<SaveSyncApiClient>,
    private val payloadCodec: SyncPayloadCodec,
    private val saveHandlerRegistry: PlatformSaveHandlerRegistry,
    private val saveAccessNotices: SaveAccessNotices,
    private val saveOwnershipTracker: SaveOwnershipTracker,
    private val accountSwitchMarkerStore: com.nendo.argosy.data.preferences.AccountSwitchMarkerStore,
    private val fileAccessLayer: com.nendo.argosy.data.storage.FileAccessLayer,
    private val gameArtDao: com.nendo.argosy.data.local.dao.GameArtDao,
    private val diskJudge: ActiveSaveDiskJudge
) {
    sealed interface RefreshOutcome {
        data object Dirtied : RefreshOutcome
        data object Unchanged : RefreshOutcome
        data class Unreadable(val dirPath: String) : RefreshOutcome
    }

    private data class SystemSaveScan(val newestMillis: Long, val wholePath: Boolean)

    /**
     * Queues a save upload under the signed-in account. For the slot in play it pins a copy of the
     * save on disk; a null channel stays unpinned and reads the disk when it is sent. For a slot the
     * game is not on, that slot's newest kept version is queued, or nothing.
     */
    suspend fun queueUpload(
        gameId: Long,
        emulatorId: String,
        localPath: String,
        channelName: String? = null
    ) {
        val game = gameDao.getById(gameId) ?: return
        val rommId = game.rommId ?: return
        val ownerUserId = syncPreferencesRepository.getRommUserId()
        val cacheId = if (activeSaveRepository.isInPlay(gameId, channelName, game.localPath)) {
            channelName?.let { pinCacheForQueuedUpload(gameId, emulatorId, localPath, it) }
        } else {
            val kept = SaveSyncApiClient.newestKeptOf(saveCacheManager.get().getCachesForGameOnce(gameId), channelName, ownerUserId)
            if (kept == null) {
                Logger.info(TAG, "[SaveSync] QUEUE gameId=$gameId channel=$channelName | The game is on another slot and no version of this one is kept, queueing nothing")
                return
            }
            kept.id
        }

        val payload = SaveFilePayload(emulatorId = emulatorId, channelName = channelName)
        saveCacheDao.lockWaitingInOtherSlots(gameId, ownerUserId, channelName)
        pendingSyncQueueDao.deleteByGameAndType(gameId, SyncType.SAVE_FILE, ownerUserId)
        pendingSyncQueueDao.insert(
            PendingSyncQueueEntity(
                gameId = gameId,
                rommId = rommId,
                syncType = SyncType.SAVE_FILE,
                priority = SyncPriority.SAVE_FILE,
                payloadJson = payloadCodec.encode(payload),
                ownerUserId = ownerUserId,
                cacheId = cacheId
            )
        )
    }

    /**
     * Takes the uploads waiting in the slot of [channelName] off the queue, after the player chose
     * another save. A pinned version is locked and stays in the cache. With [restoredCacheId] that
     * version's own upload stays, and one that reads the save on disk goes, whatever its slot.
     */
    suspend fun dropSupersededUploads(gameId: Long, channelName: String?, restoredCacheId: Long? = null) {
        val slots = com.nendo.argosy.domain.model.SaveSlotClassifier.storedChannelsFor(channelName)
        pendingSyncQueueDao.getByGameIdForOwner(gameId, syncPreferencesRepository.getRommUserId())
            .filter { it.syncType == SyncType.SAVE_FILE }
            .filterNot { restoredCacheId != null && it.cacheId == restoredCacheId }
            .filter { row ->
                restoredCacheId != null && row.cacheId == null ||
                    payloadCodec.decodeSaveFile(row.payloadJson)?.let { it.channelName in slots } == true
            }
            .forEach { row ->
                row.cacheId?.let { saveCacheDao.setLocked(it, true) }
                pendingSyncQueueDao.deleteById(row.id)
            }
    }

    private suspend fun pinCacheForQueuedUpload(
        gameId: Long,
        emulatorId: String,
        localPath: String,
        channel: String
    ): Long? {
        val result = saveCacheManager.get().cacheCurrentSave(
            gameId = gameId,
            emulatorId = emulatorId,
            savePath = localPath,
            channelName = channel
        )
        return when (result) {
            is SaveCacheManager.CacheResult.Created -> result.cacheId.takeIf { it > 0L }
            is SaveCacheManager.CacheResult.Duplicate -> result.cacheId
            SaveCacheManager.CacheResult.Failed -> null
        }
    }

    suspend fun scanAndQueueLocalChanges(secureSaves: Boolean): Int = withContext(Dispatchers.IO) {
        com.nendo.argosy.data.sync.SaveFolderGate.await()
        if (accountSwitchMarkerStore.isSwitching()) {
            Logger.info(TAG, "[SaveSync] SCAN | account switch in progress, not adopting on-disk saves")
            return@withContext 0
        }
        val ownerUserId = syncPreferencesRepository.getRommUserId()
        val downloadedGames = gameDao.getByIdsChunked(gameDao.getDownloadedRommGameIds())
        var queued = 0
        val client = apiClient.get()
        val processedWholePaths = mutableSetOf<String>()
        val unreadableLocations = mutableListOf<SaveAccessNotices.InaccessibleLocation>()

        for (game in downloadedGames) {
            val emulatorId = client.resolveEmulatorForGame(game) ?: continue
            if (savePathResolver.holdsBackSync(game, emulatorId)) continue
            val activeChannel = activeSaveRepository.getActiveChannel(game.id)

            if (!secureSaves) {
                when (val outcome = refreshCacheFromSystem(game, emulatorId, activeChannel, ownerUserId, processedWholePaths)) {
                    RefreshOutcome.Dirtied -> queued++
                    is RefreshOutcome.Unreadable ->
                        unreadableLocations.add(SaveAccessNotices.InaccessibleLocation(outcome.dirPath, emulatorId))
                    RefreshOutcome.Unchanged -> Unit
                }
                continue
            }

            val emulatorPackage = emulatorResolver.getEmulatorPackageForGame(game.id, game.platformId, game.platformSlug)
            val coreName = client.resolveCoreForGame(game, emulatorId)

            val savePath = savePathResolver.discoverSavePath(
                emulatorId = emulatorId,
                gameTitle = game.title,
                platformSlug = game.platformSlug,
                romPath = game.localPath,
                cachedSaveId = game.saveId ?: game.titleId,
                coreName = coreName,
                emulatorPackage = emulatorPackage,
                gameId = game.id
            ) ?: continue

            val localFile = File(savePath)
            if (!localFile.exists()) continue

            val localModified = if (localFile.isDirectory) {
                Instant.ofEpochMilli(savePathResolver.findNewestFileTime(savePath))
            } else {
                Instant.ofEpochMilli(localFile.lastModified())
            }

            val syncEntity = saveSyncDao.getByGameEmulatorAndChannel(
                game.id, emulatorId, SaveSyncApiClient.syncKeyOf(activeChannel), ownerUserId
            )
            if (hasOpenChoice(syncEntity) || movedSaveToAskAbout(syncEntity, savePath, ownerUserId) != null) continue
            val lastSynced = syncEntity?.lastSyncedAt

            if (lastSynced == null || localModified.isAfter(lastSynced)) {
                Logger.debug(TAG, "[SaveSync] SCAN gameId=${game.id} | Local newer than sync | local=$localModified, lastSync=$lastSynced")
                queueUpload(game.id, emulatorId, savePath, activeChannel)
                queued++
            }
        }

        if (secureSaves) {
            Logger.info(TAG, "[SaveSync] SCAN | Queued $queued local saves for upload")
        } else {
            saveAccessNotices.publishPass(unreadableLocations)
            Logger.info(TAG, "[SaveSync] SCAN | Refreshed $queued save caches from system | unreadableLocations=${unreadableLocations.size}")
        }
        queued
    }

    suspend fun refreshCacheFromSystem(
        gameId: Long,
        emulatorId: String,
        channelName: String?,
        ownerUserId: Long?
    ): RefreshOutcome {
        val game = gameDao.getById(gameId) ?: return RefreshOutcome.Unchanged
        return refreshCacheFromSystem(game, emulatorId, channelName, ownerUserId)
    }

    /**
     * Secure-saves-OFF preamble: reconciles the save cache with the on-system save so
     * existing dirty-flag logic sees off-Argosy changes. Never call in secure-saves-ON flows.
     *
     * [ownerUserId] is resolved once by the caller and passed down: a scan walks every downloaded
     * game and the account must not be re-read part way through one pass.
     */
    suspend fun refreshCacheFromSystem(
        game: GameEntity,
        emulatorId: String,
        channelName: String?,
        ownerUserId: Long?,
        processedWholePaths: MutableSet<String>? = null
    ): RefreshOutcome = withContext(Dispatchers.IO) {
        val channel = channelName ?: SaveSyncApiClient.AUTOSAVE_SLOT_NAME
        if (isStateChannel(channel)) return@withContext RefreshOutcome.Unchanged
        if (game.localPath == null || savePathResolver.holdsBackSync(game, emulatorId)) return@withContext RefreshOutcome.Unchanged
        if (saveCacheDao.getMostRecent(game.id, syncPreferencesRepository.getRommUserId())?.isHardcore == true) {
            Logger.debug(TAG, "[SaveSync] REFRESH gameId=${game.id} | latest cache is hardcore, skipping on-system derivation")
            return@withContext RefreshOutcome.Unchanged
        }

        val savePath = when (val lookup = lookupSystemSave(game, emulatorId)) {
            is SaveLookup.Found -> lookup.path
            SaveLookup.Absent -> return@withContext RefreshOutcome.Unchanged
            is SaveLookup.Unreadable -> {
                Logger.debug(TAG, "[SaveSync] REFRESH gameId=${game.id} | save location unreadable, leaving cache untouched | dir=${lookup.dirPath}")
                saveAccessNotices.record(lookup.dirPath, emulatorId)
                return@withContext RefreshOutcome.Unreadable(lookup.dirPath)
            }
        }

        val localFile = File(savePath)
        if (!localFile.exists()) return@withContext RefreshOutcome.Unchanged

        val scan = if (localFile.isDirectory) {
            scanFolderSave(game, savePath) ?: return@withContext RefreshOutcome.Unchanged
        } else {
            SystemSaveScan(newestMillis = localFile.lastModified(), wholePath = true)
        }

        if (scan.wholePath && processedWholePaths != null) {
            val pathKey = runCatching { localFile.canonicalPath }.getOrDefault(savePath)
            if (!processedWholePaths.add(pathKey)) {
                Logger.debug(TAG, "[SaveSync] REFRESH gameId=${game.id} | resolved path already processed this pass | path=$pathKey")
                return@withContext RefreshOutcome.Unchanged
            }
        }

        val claim = saveOwnershipTracker.claim(savePath, emulatorId)
        if (claim is SaveClaim.Foreign) {
            Logger.info(
                TAG,
                "[SaveSync] REFRESH gameId=${game.id} channel=$channel | on-system save belongs to user ${claim.ownerUserId}, not adopting | path=$savePath"
            )
            return@withContext RefreshOutcome.Unchanged
        }

        val tracked = saveSyncDao.getByGameEmulatorAndChannel(game.id, emulatorId, SaveSyncApiClient.syncKeyOf(channel), ownerUserId)
        if (hasOpenChoice(tracked) || movedSaveToAskAbout(tracked, savePath, ownerUserId) != null) return@withContext RefreshOutcome.Unchanged

        val latest = saveCacheDao.getMostRecentInChannel(game.id, syncPreferencesRepository.getRommUserId(), channel)
        if (latest == null) {
            Logger.debug(TAG, "[SaveSync] REFRESH gameId=${game.id} channel=$channel | no cache entry, adopting on-system save")
            return@withContext if (cacheSystemSave(game.id, emulatorId, savePath, channelName)) RefreshOutcome.Dirtied else RefreshOutcome.Unchanged
        }

        val anchor = tracked?.localUpdatedAt ?: latest.cachedAt
        val anchorMillis = anchor.toEpochMilli()
        val dirty = if (localFile.isDirectory) {
            scan.newestMillis > anchorMillis
        } else {
            scan.newestMillis > anchorMillis && systemDiffersFromCache(savePath, latest)
        }
        if (!dirty) return@withContext RefreshOutcome.Unchanged

        Logger.debug(TAG, "[SaveSync] REFRESH gameId=${game.id} channel=$channel | on-system save newer than anchor=$anchor, caching as dirty")
        if (cacheSystemSave(game.id, emulatorId, savePath, channelName)) RefreshOutcome.Dirtied else RefreshOutcome.Unchanged
    }

    /**
     * Where [emulatorId] keeps [game]'s save on this device, found, absent or unreadable. A null
     * [coreName] is resolved the way the launch resolves it.
     */
    suspend fun lookupSystemSave(game: GameEntity, emulatorId: String, coreName: String? = null): SaveLookup =
        savePathResolver.discoverSavePathChecked(
            emulatorId = emulatorId,
            gameTitle = game.title,
            platformSlug = game.platformSlug,
            romPath = game.localPath,
            cachedSaveId = game.saveId ?: game.titleId,
            coreName = coreName ?: apiClient.get().resolveCoreForGame(game, emulatorId),
            emulatorPackage = emulatorResolver.getEmulatorPackageForGame(game.id, game.platformId, game.platformSlug),
            gameId = game.id
        )

    private suspend fun scanFolderSave(game: GameEntity, savePath: String): SystemSaveScan? {
        val handler = saveHandlerRegistry.getFolderHandler(game.platformSlug)
            ?: return SystemSaveScan(savePathResolver.findNewestFileTime(savePath), wholePath = true)
        val saveId = game.saveId ?: game.titleId ?: refreshedSaveId(game.id)
        if (saveId == null) {
            Logger.debug(TAG, "[SaveSync] REFRESH gameId=${game.id} | folder save without saveId, skipping to avoid whole-card scan | path=$savePath")
            return null
        }
        if (handler.isEntryForSaveId(File(savePath).name, saveId)) {
            return SystemSaveScan(savePathResolver.findNewestFileTime(savePath), wholePath = true)
        }
        val matched = handler.findAllSaveFoldersBySaveId(savePath, saveId)
        if (matched.isNotEmpty()) {
            return SystemSaveScan(matched.maxOf { savePathResolver.findNewestFileTime(it) }, wholePath = false)
        }
        if (handler.constructSavePath(savePath, saveId) == savePath) {
            Logger.debug(TAG, "[SaveSync] REFRESH gameId=${game.id} | shared card has no entries for saveId=$saveId | path=$savePath")
            return null
        }
        return SystemSaveScan(savePathResolver.findNewestFileTime(savePath), wholePath = true)
    }

    private suspend fun refreshedSaveId(gameId: Long): String? =
        gameDao.getById(gameId)?.let { it.saveId ?: it.titleId }

    private suspend fun systemDiffersFromCache(savePath: String, latest: SaveCacheEntity): Boolean {
        val systemHash = saveCacheManager.get().calculateLocalSaveHash(savePath, latest.gameId, latest.emulatorId)
            ?: return false
        return systemHash != latest.contentHash
    }

    sealed interface DiskCheck {
        data object Matches : DiskCheck
        data object Adopted : DiskCheck
        data object Restored : DiskCheck
        data object Untouched : DiskCheck
        data class Undecided(val savePath: String, val unsentOnDisk: Boolean = false) : DiskCheck
        data object Failed : DiskCheck
        data class Unreadable(val dirPath: String) : DiskCheck
    }

    suspend fun checkDiskAgainstActive(
        gameId: Long,
        emulatorId: String,
        channelName: String?,
        secureSaves: Boolean,
        ownerUserId: Long?
    ): DiskCheck {
        val game = gameDao.getById(gameId) ?: return DiskCheck.Untouched
        return checkDiskAgainstActive(game, emulatorId, channelName, secureSaves, ownerUserId)
    }

    suspend fun checkDiskAgainstActive(
        game: GameEntity,
        emulatorId: String,
        channelName: String?,
        secureSaves: Boolean,
        ownerUserId: Long?
    ): DiskCheck = withContext(Dispatchers.IO) {
        val channel = channelName ?: SaveSyncApiClient.AUTOSAVE_SLOT_NAME
        if (isStateChannel(channel) || game.localPath == null) {
            return@withContext DiskCheck.Untouched
        }
        val active = activeSaveRepository.getActiveRow(game.id)
        if (active?.isHardcore == true || saveCacheDao.getMostRecent(game.id, ownerUserId)?.isHardcore == true) {
            Logger.debug(TAG, "[SaveSync] DISK gameId=${game.id} | hardcore save in play, leaving the disk to the hardcore gate")
            return@withContext DiskCheck.Untouched
        }
        if (active != null && active.emulatorId != emulatorId) {
            Logger.debug(TAG, "[SaveSync] DISK gameId=${game.id} | active cache id=${active.id} belongs to emulator=${active.emulatorId}, not $emulatorId; the cross-emulator migrator owns it")
            return@withContext DiskCheck.Untouched
        }
        reconcileDisk(game, emulatorId, channelName, active, secureSaves, ownerUserId, expectedExtension = null)
    }

    /**
     * The disk check against [active] for [emulatorId], whichever emulator wrote [active]. A
     * non-null [expectedExtension] writes nothing to a save path with another extension. Without
     * [mayAsk] a save that never reached the server is backed up and replaced.
     */
    suspend fun reconcileDisk(
        game: GameEntity,
        emulatorId: String,
        channelName: String?,
        active: SaveCacheEntity?,
        secureSaves: Boolean,
        ownerUserId: Long?,
        expectedExtension: String?,
        mayAsk: Boolean = true
    ): DiskCheck = withContext(Dispatchers.IO) {
        if (savePathResolver.holdsTwinnedCard(game, emulatorId)) return@withContext DiskCheck.Untouched
        val channel = channelName ?: SaveSyncApiClient.AUTOSAVE_SLOT_NAME
        val client = apiClient.get()
        val coreName = client.resolveCoreForGame(game, emulatorId)
        val cacheManager = saveCacheManager.get()
        val savePath = when (val lookup = lookupSystemSave(game, emulatorId, coreName)) {
            is SaveLookup.Found -> lookup.path
            SaveLookup.Absent -> {
                if (active == null) return@withContext DiskCheck.Untouched
                val target = savePathResolver.constructSavePath(
                    emulatorId = emulatorId,
                    gameTitle = game.title,
                    platformSlug = game.platformSlug,
                    romPath = game.localPath,
                    coreName = coreName,
                    cachedSaveId = game.saveId ?: game.titleId,
                    gameId = game.id,
                    emulatorPackage = emulatorResolver.getEmulatorPackageForGame(game.id, game.platformId, game.platformSlug)
                ) ?: return@withContext DiskCheck.Untouched
                if (!hasExtension(target, expectedExtension)) return@withContext DiskCheck.Failed
                Logger.info(TAG, "[SaveSync] DISK gameId=${game.id} | no save on disk for emulator=$emulatorId, placing active cache id=${active.id} | path=$target")
                if (!cacheManager.restoreSave(active.id, target, emulatorId)) return@withContext DiskCheck.Failed
                followTo(saveSyncDao.getByGameEmulatorAndChannel(game.id, emulatorId, SaveSyncApiClient.syncKeyOf(channel), ownerUserId), target)
                return@withContext DiskCheck.Restored
            }
            is SaveLookup.Unreadable -> {
                saveAccessNotices.record(lookup.dirPath, emulatorId)
                return@withContext DiskCheck.Unreadable(lookup.dirPath)
            }
        }

        val diskHash = cacheManager.calculateLocalSaveHash(savePath, game.id, emulatorId)
            ?: return@withContext DiskCheck.Untouched
        if (mayAsk && asksAboutCutOffCard(game, emulatorId, channel, savePath, ownerUserId)) {
            return@withContext DiskCheck.Undecided(savePath, unsentOnDisk = true)
        }

        if (active == null) {
            if (saveOwnershipTracker.claim(savePath, emulatorId) is SaveClaim.Foreign) return@withContext DiskCheck.Untouched
            val row = saveSyncDao.getByGameEmulatorAndChannel(game.id, emulatorId, SaveSyncApiClient.syncKeyOf(channel), ownerUserId)
            if (mayAsk) openChoicePath(row, savePath, ownerUserId)?.let { return@withContext DiskCheck.Undecided(it) }
            followTo(row, savePath)
            Logger.info(TAG, "[SaveSync] DISK gameId=${game.id} | no active version, adopting the disk save | path=$savePath")
            return@withContext if (cacheSystemSave(game.id, emulatorId, savePath, channelName)) DiskCheck.Adopted else DiskCheck.Untouched
        }

        val judgement = diskJudge.judge(game.id, emulatorId, channel, savePath, diskHash, active, secureSaves, ownerUserId)
        val syncRow = judgement.syncRow
        val isOpen = syncRow?.syncStatus == SaveSyncEntity.STATUS_CONFLICT
        if (isOpen || mayAsk && judgement.verdict != DiskVerdict.Matches) {
            openChoicePath(syncRow, savePath, ownerUserId)?.let {
                Logger.info(TAG, "[SaveSync] DISK gameId=${game.id} | two saves to choose between, leaving the one on disk | path=$it")
                return@withContext DiskCheck.Undecided(it)
            }
        }
        when (val verdict = judgement.verdict) {
            DiskVerdict.Matches -> {
                com.nendo.argosy.data.sync.PlacedSaves.note(game.id, savePath)
                followTo(syncRow, savePath)
                return@withContext DiskCheck.Matches
            }
            is DiskVerdict.Progress -> {
                Logger.info(TAG, "[SaveSync] DISK gameId=${game.id} | disk matches unsynced cache id=${verdict.cacheId}, keeping it as the active version")
                followTo(syncRow, savePath)
                activeSaveRepository.activateCache(game.id, verdict.cacheId)
                return@withContext DiskCheck.Adopted
            }
            DiskVerdict.Foreign -> return@withContext DiskCheck.Untouched
            DiskVerdict.Adopt -> {
                Logger.info(TAG, "[SaveSync] DISK gameId=${game.id} | disk differs from active cache id=${active.id}, adopting it (Secure Saves off) | path=$savePath")
                followTo(syncRow, savePath)
                cacheSystemSave(game.id, emulatorId, savePath, channelName)
                return@withContext DiskCheck.Adopted
            }
            DiskVerdict.ProtectThenRestore -> Unit
        }
        if (mayAsk && awaitsChoice(game.id, ownerUserId, syncRow, savePath, diskHash)) {
            Logger.warn(TAG, "[SaveSync] DISK gameId=${game.id} | leaving the save on disk until the player chooses | path=$savePath, knownPath=${syncRow?.localSavePath}, status=${syncRow?.syncStatus}")
            return@withContext DiskCheck.Undecided(savePath, unsentOnDisk = true)
        }

        if (!hasExtension(savePath, expectedExtension)) return@withContext DiskCheck.Failed
        Logger.info(TAG, "[SaveSync] DISK gameId=${game.id} | disk differs from active cache id=${active.id}, restoring it (Secure Saves on) | path=$savePath")
        withContext(NonCancellable) {
            followTo(syncRow, savePath)
            if (!replaceDisk(game, emulatorId, active, savePath)) return@withContext DiskCheck.Failed
            val placedHash = cacheManager.calculateLocalSaveHash(savePath, game.id, emulatorId)
            if (syncRow != null && placedHash != null && syncRow.rommSaveId != null && syncRow.rommSaveId == active.rommSaveId) {
                saveSyncDao.updateLocalContentHash(syncRow.id, placedHash)
            }
            DiskCheck.Restored
        }
    }

    internal var asksBeforeReplacing = com.nendo.argosy.platform.PlatformFeatures.asksBeforeReplacingSaves

    /**
     * Whether a save with these [hashes] on disk never reached the server, so that only the player can
     * let it go.
     */
    suspend fun awaitsChoice(gameId: Long, ownerUserId: Long?, hashes: Set<String>): Boolean =
        asksBeforeReplacing && hashes.none { hash ->
            saveCacheDao.getAllByGameAndHash(gameId, ownerUserId, hash).any { it.rommSaveId != null }
        }

    private suspend fun followTo(row: SaveSyncEntity?, savePath: String) {
        if (asksBeforeReplacing && row?.localSavePath != null && row.localSavePath != savePath) {
            saveSyncDao.updateLocalSavePath(row.id, savePath)
        }
    }

    /**
     * Opens the question when sync last kept this save in another core's folder and the file at
     * [savePath], the one the game uses, differs. Returns the file to ask about, or null. An open
     * question stays with a file that never reached the server.
     */
    private suspend fun movedSaveToAskAbout(row: SaveSyncEntity?, savePath: String, ownerUserId: Long?): String? {
        if (!asksBeforeReplacing || row == null) return null
        val activeHash = saveCacheDao.getActive(row.gameId, ownerUserId)?.contentHash
        if (!saveCacheManager.get().movedAndDiffers(row, savePath, activeHash)) return null
        val stored = row.localSavePath
        if (row.syncStatus == SaveSyncEntity.STATUS_CONFLICT && stored != null) {
            val storedHash = saveCacheManager.get().calculateLocalSaveHash(stored, row.gameId, row.emulatorId)
            if (storedHash != null && awaitsChoice(row.gameId, ownerUserId, setOf(storedHash))) return stored
        }
        Logger.warn(TAG, "[SaveSync] MOVED gameId=${row.gameId} | $savePath differs from the save in ${row.localSavePath}; asking before either is used")
        saveSyncDao.upsert(row.copy(localSavePath = savePath, syncStatus = SaveSyncEntity.STATUS_CONFLICT))
        return savePath
    }

    /**
     * Whether a question about two RetroArch saves is open for this game, or opens now because sync
     * was last working in another core's folder.
     */
    suspend fun asksAboutMovedSave(gameId: Long, emulatorId: String, channelName: String?): Boolean {
        if (!asksBeforeReplacing) return false
        val game = gameDao.getById(gameId) ?: return false
        val owner = syncPreferencesRepository.getRommUserId()
        val row = saveSyncDao.getByGameEmulatorAndChannel(game.id, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), owner) ?: return false
        val path = (lookupSystemSave(game, emulatorId) as? SaveLookup.Found)?.path ?: return false
        return movedSaveToAskAbout(row, path, owner) != null
    }

    suspend fun holdsTwinnedCard(gameId: Long): Boolean = twinnedCard(gameId) != null

    suspend fun holdsBackSync(gameId: Long): Boolean {
        val game = gameDao.getById(gameId) ?: return false
        val emulatorId = emulatorResolver.getEmulatorIdForGame(game.id, game.platformId, game.platformSlug) ?: return false
        return savePathResolver.holdsBackSync(game, emulatorId)
    }

    suspend fun twinnedCard(gameId: Long): com.nendo.argosy.data.sync.platform.TwinnedCard? {
        val game = gameDao.getById(gameId) ?: return null
        val emulatorId = emulatorResolver.getEmulatorIdForGame(game.id, game.platformId, game.platformSlug) ?: return null
        return savePathResolver.twinnedCard(game, emulatorId)
    }

    /**
     * The question about two saves that is open for this game, or null. [asksAtLaunch] is false where
     * starting the game leaves the save alone: a variant, a hardcore save, another emulator's save.
     */
    data class OpenSaveQuestion(val gameTitle: String, val rommId: Long, val savePath: String, val asksAtLaunch: Boolean)

    suspend fun openQuestion(gameId: Long, emulatorId: String, channelName: String?): OpenSaveQuestion? {
        if (!asksBeforeReplacing) return null
        val game = gameDao.getById(gameId) ?: return null
        val rommId = game.rommId ?: return null
        val owner = syncPreferencesRepository.getRommUserId()
        val found = (lookupSystemSave(game, emulatorId) as? SaveLookup.Found)?.path ?: return null
        asksAboutCutOffCard(game, emulatorId, channelName, found, owner)
        val row = saveSyncDao.getByGameEmulatorAndChannel(game.id, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), owner) ?: return null
        val asked = movedSaveToAskAbout(row, found, owner)
            ?: (row.localSavePath?.takeIf { File(it).exists() } ?: found).takeIf { hasOpenChoice(row) }
            ?: return null
        val active = activeSaveRepository.getActiveRow(game.id)
        val leavesSaveAlone = game.localPath == null || active?.isHardcore == true || active != null && active.emulatorId != emulatorId ||
            saveCacheDao.getMostRecent(game.id, owner)?.isHardcore == true ||
            game.activeVariantFileId != null || game.lastPlayedFileId != null
        return OpenSaveQuestion(game.title, rommId, asked, asksAtLaunch = !leavesSaveAlone)
    }

    private suspend fun openChoicePath(row: SaveSyncEntity?, savePath: String, ownerUserId: Long?): String? {
        if (!asksBeforeReplacing || row == null) return null
        return movedSaveToAskAbout(row, savePath, ownerUserId)
            ?: if (row.syncStatus == SaveSyncEntity.STATUS_CONFLICT) row.localSavePath?.takeIf { File(it).isFile } ?: savePath else null
    }

    private suspend fun asksAboutCutOffCard(
        game: GameEntity,
        emulatorId: String,
        channelName: String?,
        savePath: String,
        ownerUserId: Long?
    ): Boolean {
        if (!asksBeforeReplacing) return false
        val cutOff = (savePathResolver.gciFilesOf(game, emulatorId) + savePath).distinct().filter(savePathResolver::wasPlacingCutOff)
        if (cutOff.isEmpty()) return false
        val rommId = game.rommId ?: return false
        val key = SaveSyncApiClient.syncKeyOf(channelName)
        val row = saveSyncDao.getByGameEmulatorAndChannel(game.id, emulatorId, key, ownerUserId)
            ?: SaveSyncEntity(
                gameId = game.id, rommId = rommId, emulatorId = emulatorId, channelName = key,
                syncStatus = SaveSyncEntity.STATUS_CONFLICT, ownerUserId = ownerUserId
            )
        Logger.warn(TAG, "[SaveSync] DISK gameId=${game.id} | placing files on the card was cut off, asking which save to use | path=$savePath")
        saveSyncDao.upsert(row.copy(localSavePath = savePath, syncStatus = SaveSyncEntity.STATUS_CONFLICT))
        cutOff.forEach(savePathResolver::forgetCutOff)
        return true
    }

    private suspend fun hasOpenChoice(row: SaveSyncEntity?): Boolean =
        asksBeforeReplacing && row?.syncStatus == SaveSyncEntity.STATUS_CONFLICT &&
            row.rommSaveId?.let { syncPreferencesRepository.isServerSaveDeclined(row.gameId, it) } != true

    /**
     * True while only the player can say whether the save at [savePath] gives way to the active
     * version, because these bytes never reached the server.
     */
    private suspend fun awaitsChoice(
        gameId: Long,
        ownerUserId: Long?,
        syncRow: SaveSyncEntity?,
        savePath: String,
        diskHash: String
    ): Boolean {
        if (!awaitsChoice(gameId, ownerUserId, setOf(diskHash))) return false
        syncRow?.let { saveSyncDao.upsert(it.copy(localSavePath = savePath, syncStatus = SaveSyncEntity.STATUS_CONFLICT)) }
        return true
    }

    suspend fun placeVersion(game: GameEntity, emulatorId: String, version: SaveCacheEntity, savePath: String): Boolean =
        if (File(savePath).exists()) replaceDisk(game, emulatorId, version, savePath)
        else saveCacheManager.get().let { it.protectCard(game, emulatorId, savePath) && it.restoreSave(version.id, savePath, emulatorId) }

    suspend fun canPlace(version: SaveCacheEntity): Boolean = saveCacheManager.get().isRestorable(version)

    suspend fun putBack(game: GameEntity, emulatorId: String, path: String, hashBefore: String): Boolean =
        saveCacheManager.get().putBack(apiClient.get(), game, emulatorId, path, hashBefore)

    /**
     * Puts [version] at [savePath], after backing up what is there. The backup is put back when that
     * fails, and nothing is written without one. With [locksUnsent] the backup of a save that never
     * reached the server is kept for good.
     */
    suspend fun replaceDisk(
        game: GameEntity,
        emulatorId: String,
        version: SaveCacheEntity,
        savePath: String,
        locksUnsent: Boolean = false
    ): Boolean {
        val cacheManager = saveCacheManager.get()
        if (asksBeforeReplacing && !cacheManager.isRestorable(version)) return false
        val rollbackId = when (val rollback = cacheManager.cacheAsRollback(game.id, emulatorId, savePath)) {
            is SaveCacheManager.CacheResult.Created -> rollback.cacheId
            is SaveCacheManager.CacheResult.Duplicate -> rollback.cacheId
            SaveCacheManager.CacheResult.Failed -> return false
        }
        if (locksUnsent) {
            val replaced = cacheManager.contentHashOf(rollbackId)
            if (replaced != null && awaitsChoice(game.id, syncPreferencesRepository.getRommUserId(), setOf(replaced))) {
                saveCacheDao.setLocked(rollbackId, true)
            }
        }
        val roots = cacheManager.archiveRootNames(version.id)
        val placed = apiClient.get().clearSavesBeforeRestore(savePath, game.platformSlug, game.saveId ?: game.titleId, roots) &&
            cacheManager.restoreSave(version.id, savePath, emulatorId)
        if (!placed) {
            val putBack = cacheManager.restoreSave(rollbackId, savePath, emulatorId)
            Logger.error(TAG, "[SaveSync] DISK gameId=${game.id} | restore of cache id=${version.id} failed; disk save put back from rollback id=$rollbackId ok=$putBack")
        }
        return placed
    }

    private fun hasExtension(path: String, expectedExtension: String?): Boolean {
        if (expectedExtension == null) return true
        val matches = File(path).extension.equals(expectedExtension, ignoreCase = true)
        if (!matches) {
            Logger.info(TAG, "[SaveSync] DISK | save path $path is not a .$expectedExtension file, writing nothing")
        }
        return matches
    }

    private suspend fun cacheSystemSave(
        gameId: Long,
        emulatorId: String,
        savePath: String,
        channelName: String?
    ): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        val result = saveCacheManager.get().cacheCurrentSave(
            gameId = gameId,
            emulatorId = emulatorId,
            savePath = savePath,
            channelName = channelName,
            needsRemoteSync = true
        )
        result is SaveCacheManager.CacheResult.Created
    }

    suspend fun rommIdOf(gameId: Long): Long? = gameDao.getById(gameId)?.rommId

    /**
     * True when [save] on RomM came from a version kept before, or equal to, the one at [path].
     */
    suspend fun isNoNewerThan(save: com.nendo.argosy.data.remote.romm.RomMSave, gameId: Long, emulatorId: String, path: String): Boolean {
        val owner = syncPreferencesRepository.getRommUserId()
        val diskHash = saveCacheManager.get().calculateLocalSaveHash(path, gameId, emulatorId) ?: return false
        val onDisk = saveCacheDao.getAllByGameAndHash(gameId, owner, diskHash).maxOfOrNull { it.id } ?: return false
        val sent = saveCacheDao.getAllByServerSave(gameId, owner, save.id).ifEmpty {
            save.contentHash?.takeIf { apiClient.get().getCapabilities().trustsServerHash }
                ?.let { saveCacheDao.getAllByGameAndHash(gameId, owner, it) }.orEmpty()
        }
        return sent.isNotEmpty() && sent.minOf { it.id } <= onDisk
    }

    private suspend fun isStillPending(entity: SaveSyncEntity, ownerUserId: Long?): Boolean {
        if (accountSwitchMarkerStore.isSwitching() || syncPreferencesRepository.getRommUserId() != ownerUserId) return false
        if (accountSwitchMarkerStore.isPlaying(entity.gameId)) return false
        val now = saveSyncDao.getByGameEmulatorAndChannel(
            entity.gameId, entity.emulatorId, SaveSyncApiClient.syncKeyOf(entity.channelName), ownerUserId
        ) ?: return false
        if (now.syncStatus != entity.syncStatus || now.rommSaveId != entity.rommSaveId) return false
        val romPath = gameDao.getById(entity.gameId)?.localPath ?: return false
        return serverSaveGate.holdFor(entity.gameId, romPath, entity.channelName, entity.serverUpdatedAt) == null
    }

    private suspend fun placeableGame(entity: SaveSyncEntity, ownerUserId: Long?): GameEntity? {
        val game = gameDao.getById(entity.gameId) ?: return null
        if (game.localPath == null) {
            Logger.debug(TAG, "downloadPendingServerSaves: skipping non-installed gameId=${entity.gameId} silently")
            return null
        }
        if (savePathResolver.holdsBackSync(game, entity.emulatorId)) return null
        serverSaveGate.holdFor(entity.gameId, game.localPath, entity.channelName, entity.serverUpdatedAt)?.let { hold ->
            Logger.info(TAG, "[SaveSync] DOWNLOAD gameId=${entity.gameId} channel=${entity.channelName} | Not placed on disk: ${hold.reason}")
            if (hold is ServerSaveHold.Superseded && entity.syncStatus == SaveSyncEntity.STATUS_SERVER_NEWER) {
                saveSyncDao.upsert(entity.copy(syncStatus = SaveSyncEntity.STATUS_SYNCED))
            }
            return null
        }
        val currentPath = if (asksBeforeReplacing) (lookupSystemSave(game, entity.emulatorId) as? SaveLookup.Found)?.path else null
        if (currentPath != null && movedSaveToAskAbout(entity, currentPath, ownerUserId) != null) {
            Logger.warn(TAG, "[SaveSync] DOWNLOAD gameId=${entity.gameId} channel=${entity.channelName} | Two saves for this game on this computer; downloading nothing until the player chooses")
            return null
        }
        val serverSaveId = entity.rommSaveId
        if (serverSaveId != null && syncPreferencesRepository.isServerSaveDeclined(entity.gameId, serverSaveId)) {
            saveSyncDao.upsert(entity.copy(syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD))
            (currentPath ?: entity.localSavePath)?.let { queueUpload(entity.gameId, entity.emulatorId, it, entity.channelName) }
            return null
        }
        val unsentPath = listOfNotNull(currentPath, entity.localSavePath).distinct()
            .firstOrNull { holdsUnsentChange(entity, it, ownerUserId) }
        if (unsentPath != null) {
            if (entity.syncStatus != SaveSyncEntity.STATUS_CONFLICT || entity.localSavePath != unsentPath) {
                saveSyncDao.upsert(entity.copy(localSavePath = unsentPath, syncStatus = SaveSyncEntity.STATUS_CONFLICT))
            }
            Logger.warn(
                TAG,
                "downloadPendingServerSaves: gameId=${entity.gameId} channel=${entity.channelName} changed locally since its last upload; leaving it as a conflict rather than overwriting"
            )
            return null
        }
        if (holdsUntrackedLocalSave(entity, game)) {
            if (entity.syncStatus != SaveSyncEntity.STATUS_CONFLICT) {
                saveSyncDao.upsert(entity.copy(syncStatus = SaveSyncEntity.STATUS_CONFLICT))
            }
            Logger.warn(
                TAG,
                "downloadPendingServerSaves: gameId=${entity.gameId} channel=${entity.channelName} has a save on disk with no sync record proving it older than the server's; leaving it as a conflict rather than overwriting"
            )
            return null
        }
        val heldPath = currentPath ?: entity.localSavePath?.takeIf(fileAccessLayer::exists)
        if (serverSaveId != null && heldPath != null &&
            apiClient.get().distrustsServerSave(serverSaveId, activeSaveRepository.getActiveRow(entity.gameId)?.rommSaveId)
        ) {
            saveSyncDao.upsert(entity.copy(localSavePath = heldPath, syncStatus = SaveSyncEntity.STATUS_CONFLICT))
            val kept = apiClient.get().downloadAndCacheSave(serverSaveId, entity.gameId, entity.channelName, activate = false)
            Logger.warn(TAG, "[SaveSync] DOWNLOAD gameId=${entity.gameId} channel=${entity.channelName} | Save $serverSaveId comes from, or follows one from, an older IceBreaker; keeping the local one until the player chooses | storedBeside=$kept")
            return null
        }
        return game
    }

    private fun onePerGame(pending: List<Pair<SaveSyncEntity, GameEntity>>): List<Pair<SaveSyncEntity, GameEntity>> =
        pending.groupBy { (entity, _) -> entity.gameId }.values.map { saves ->
            saves.maxWith(
                compareBy(
                    { (entity, game) -> SaveSyncApiClient.isLatestBucket(entity.channelName, game.localPath?.let { File(it).nameWithoutExtension }) },
                    { (entity, _) -> entity.serverUpdatedAt ?: Instant.EPOCH }
                )
            )
        }

    suspend fun downloadPendingServerSaves(): Int = withContext(Dispatchers.IO) {
        if (accountSwitchMarkerStore.isSwitching()) {
            Logger.info(TAG, "[SaveSync] DOWNLOAD | account switch in progress, not writing save files")
            return@withContext 0
        }
        val ownerUserId = syncPreferencesRepository.getRommUserId()
        val pendingDownloads = saveSyncDao.getPendingDownloads(ownerUserId)
        if (pendingDownloads.isEmpty()) {
            return@withContext 0
        }

        val actionable = onePerGame(pendingDownloads.mapNotNull { entity -> placeableGame(entity, ownerUserId)?.let { entity to it } })
        if (actionable.isEmpty()) {
            return@withContext 0
        }

        for ((entity, game) in actionable) {
            syncQueueManager.addOperation(
                SyncOperation(
                    gameId = entity.gameId,
                    gameName = game.title,
                    coverPath = gameArtDao.resolved(entity.gameId).coverPath,
                    direction = SyncDirection.DOWNLOAD,
                    status = SyncStatus.PENDING
                )
            )
        }

        var downloaded = 0
        val client = apiClient.get()

        for ((syncEntity, _) in actionable) {
            syncQueueManager.updateOperation(syncEntity.gameId) { it.copy(status = SyncStatus.IN_PROGRESS) }

            val fetched = SaveSendGate.ifFree(syncEntity.gameId) {
                if (!asksBeforeReplacing) {
                    client.downloadSave(syncEntity.gameId, syncEntity.emulatorId, syncEntity.channelName, knownServerSaveId = syncEntity.rommSaveId)
                } else if (isStillPending(syncEntity, ownerUserId) && placeableGame(syncEntity, ownerUserId) != null) {
                    client.downloadSave(
                        syncEntity.gameId, syncEntity.emulatorId, syncEntity.channelName, knownServerSaveId = syncEntity.rommSaveId,
                        stillWanted = { isStillPending(syncEntity, ownerUserId) }
                    ).takeIf { it is SaveSyncResult.Success || isStillPending(syncEntity, ownerUserId) }
                } else {
                    null
                }
            }
            val result = (fetched as? Gated.Done)?.value
            if (result == null) {
                syncQueueManager.removeOperation(syncEntity.gameId)
                Logger.info(TAG, "[SaveSync] DOWNLOAD gameId=${syncEntity.gameId} channel=${syncEntity.channelName} | The game or its save is in use, or was decided on during this run; fetching nothing now")
                continue
            }
            when (result) {
                is SaveSyncResult.Success -> {
                    syncQueueManager.completeOperation(syncEntity.gameId)
                    downloaded++
                }
                is SaveSyncResult.NoSaveFound,
                is SaveSyncResult.NotConfigured -> {
                    syncQueueManager.removeOperation(syncEntity.gameId)
                    Logger.debug(TAG, "downloadPendingServerSaves: skipping gameId=${syncEntity.gameId} | result=$result")
                }
                is SaveSyncResult.NeedsHardcoreResolution -> {
                    saveSyncDao.upsert(syncEntity.copy(syncStatus = SaveSyncEntity.STATUS_NEEDS_HARDCORE_RESOLUTION))
                    syncQueueManager.removeOperation(syncEntity.gameId)
                    Logger.info(TAG, "downloadPendingServerSaves: gameId=${syncEntity.gameId} needs hardcore resolution; parked row as ${SaveSyncEntity.STATUS_NEEDS_HARDCORE_RESOLUTION} and dropped from bulk queue")
                }
                is SaveSyncResult.Error -> {
                    syncQueueManager.completeOperation(syncEntity.gameId, result.message)
                }
                else -> {
                    syncQueueManager.completeOperation(syncEntity.gameId, "Download failed")
                }
            }
        }

        downloaded
    }

    suspend fun syncSavesForNewDownload(gameId: Long, rommId: Long, emulatorId: String) = withContext(Dispatchers.IO) {
        val prefs = userPreferencesRepository.preferences.first()
        if (!prefs.saveSyncEnabled) return@withContext

        val client = apiClient.get()
        val serverSaves = try {
            client.checkSavesForGame(gameId, rommId)
        } catch (e: SaveInventoryUnavailableException) {
            Logger.warn(TAG, "[SaveSync] NEW_DOWNLOAD gameId=$gameId | Server saves unavailable, skipping: ${e.message}")
            return@withContext
        }.filterNot { SaveSyncApiClient.isStateShapedSave(it) }
        if (serverSaves.isEmpty()) return@withContext

        val game = gameDao.getById(gameId) ?: return@withContext
        val romBaseName = game.localPath?.let { File(it).nameWithoutExtension }

        val canonicalEmulatorId = if (emulatorId.isBlank() || emulatorId == "default") {
            client.resolveEmulatorForGame(game) ?: run {
                Logger.warn(TAG, "syncSavesForNewDownload: cannot resolve canonical emulator for gameId=$gameId; skipping")
                return@withContext
            }
        } else emulatorId

        val slotOf = serverSaves.associateWith { save ->
            SaveSyncApiClient.syncKeyOf(SaveSyncApiClient.resolveServerChannelName(save, romBaseName))
        }
        val newestFirst = serverSaves.sortedByDescending { SaveSyncApiClient.parseTimestamp(it.updatedAt) }
        val slotInPlay = activeSaveRepository.getActiveChannel(gameId)
            .takeUnless { SaveSyncApiClient.isLatestBucket(it, romBaseName) }
            ?.let { SaveSyncApiClient.syncKeyOf(it) }
        val head = if (slotInPlay != null) {
            newestFirst.firstOrNull { SaveSyncApiClient.equalsNormalized(slotOf.getValue(it), slotInPlay) }
        } else {
            newestFirst.firstOrNull { slotOf[it] == SaveSyncApiClient.AUTOSAVE_SLOT_NAME } ?: newestFirst.first()
        }

        var cached = 0
        for (serverSave in newestFirst.asReversed()) {
            if (serverSave.id == head?.id) continue
            if (client.downloadToCache(serverSave.id, gameId, slotOf[serverSave]) != null) cached++
        }
        if (head == null) {
            Logger.info(TAG, "syncSavesForNewDownload: gameId=$gameId | the game is on slot=$slotInPlay, which the server does not have; cached=$cached, placing nothing")
            return@withContext
        }

        val headSlot = slotOf[head]
        if (holdsUnsentVersion(gameId, headSlot)) {
            client.downloadToCache(head.id, gameId, headSlot)
            putBackWithoutSaveOnDisk(game, canonicalEmulatorId, slotInPlay)
            Logger.info(TAG, "syncSavesForNewDownload: gameId=$gameId | a save of this computer still waits to be sent, placing none of RomM's over it")
            return@withContext
        }
        unknownSaveOnDisk(game, canonicalEmulatorId, serverSaves)?.let { path ->
            val owner = syncPreferencesRepository.getRommUserId()
            val existing = saveSyncDao.getByGameEmulatorAndChannel(gameId, canonicalEmulatorId, SaveSyncApiClient.syncKeyOf(headSlot), owner)
            val row = existing ?: SaveSyncEntity(
                gameId = gameId,
                rommId = rommId,
                emulatorId = canonicalEmulatorId,
                channelName = SaveSyncApiClient.syncKeyOf(headSlot),
                syncStatus = SaveSyncEntity.STATUS_CONFLICT,
                ownerUserId = owner
            )
            saveSyncDao.upsert(
                row.copy(
                    rommSaveId = head.id,
                    localSavePath = path,
                    serverUpdatedAt = SaveSyncApiClient.parseTimestamp(head.updatedAt),
                    syncStatus = SaveSyncEntity.STATUS_CONFLICT
                )
            )
            client.downloadToCache(head.id, gameId, headSlot)
            Logger.warn(TAG, "syncSavesForNewDownload: gameId=$gameId | a save the server does not have is already on disk; keeping it until the player chooses | path=$path, saveId=${head.id}")
            return@withContext
        }
        val result = client.downloadSave(gameId, canonicalEmulatorId, headSlot, skipBackup = false, knownServerSaveId = head.id)
        Logger.info(TAG, "syncSavesForNewDownload: gameId=$gameId | history cached=$cached of ${serverSaves.size - 1}, head saveId=${head.id} slot=$headSlot placed=${result::class.simpleName}")
        if (result is SaveSyncResult.Error) {
            Logger.error(TAG, "syncSavesForNewDownload: failed to place head '${head.fileName}': ${result.message}")
        }
    }

    private suspend fun holdsUnsentVersion(gameId: Long, slot: String?): Boolean =
        saveCacheDao.getByGameAndOwner(gameId, syncPreferencesRepository.getRommUserId()).any {
            it.needsRemoteSync && (it.isActive || SaveSyncApiClient.syncKeyOf(it.channelName) == SaveSyncApiClient.syncKeyOf(slot))
        }

    private suspend fun putBackWithoutSaveOnDisk(game: GameEntity, emulatorId: String, slot: String?) {
        if (lookupSystemSave(game, emulatorId) !is SaveLookup.Absent) return
        checkDiskAgainstActive(game, emulatorId, slot, secureSaves = true, syncPreferencesRepository.getRommUserId())
    }

    /**
     * Keeps the game's save as a version if it lies in [folder]. Returns the saves in there that no
     * version holds afterwards: one that cannot be kept, and files outside the emulator's known places.
     */
    suspend fun uncopiedSavesIn(folder: File, gameId: Long): List<File> = withContext(Dispatchers.IO) {
        val game = gameDao.getById(gameId) ?: return@withContext strayFiles(folder, gameId, emptyList())
        val emulatorId = apiClient.get().resolveEmulatorForGame(game)
            ?: return@withContext strayFiles(folder, gameId, emptyList())
        val path = when (val lookup = lookupSystemSave(game, emulatorId)) {
            is SaveLookup.Found -> lookup.path
            SaveLookup.Absent -> return@withContext strayFiles(folder, gameId, emptyList())
            is SaveLookup.Unreadable -> {
                val unreadable = File(lookup.dirPath).takeIf { FileNames.isWithin(it, folder) }
                return@withContext listOfNotNull(unreadable) + strayFiles(folder, gameId, emptyList())
            }
        }
        if (!FileNames.isWithin(File(path), folder)) return@withContext strayFiles(folder, gameId, emptyList())
        val found = (saveCacheManager.get().unitMemberPaths(gameId, emulatorId, path) + path).map(::File)
        val uncopied = if (isKeptAsVersion(path, gameId, emulatorId)) emptyList() else listOf(File(path))
        uncopied + strayFiles(folder, gameId, found)
    }

    private suspend fun isKeptAsVersion(path: String, gameId: Long, emulatorId: String): Boolean {
        val versions = saveCacheManager.get()
        return when (val probe = versions.probeLocalSave(path, gameId, emulatorId)) {
            SaveCacheManager.LocalSaveProbe.Absent -> true
            SaveCacheManager.LocalSaveProbe.Unreadable -> false
            is SaveCacheManager.LocalSaveProbe.Present ->
                versions.keptVersionOf(gameId, probe.contentHash) != null ||
                    versions.cacheAsRollback(gameId, emulatorId, path) !is SaveCacheManager.CacheResult.Failed
        }
    }

    private suspend fun strayFiles(folder: File, gameId: Long, found: List<File>): List<File> =
        folder.walkTopDown()
            .filter { it.isFile && it.length() > 0 && SavePathRegistry.looksLikeSave(it.name) }
            .filterNot { file -> found.any { FileNames.isWithin(file, it) } }
            .sortedBy { it.path }
            .toList()
            .filterNot { saveCacheManager.get().holdsContentOf(it, gameId) }

    private suspend fun unknownSaveOnDisk(game: GameEntity, emulatorId: String, serverSaves: List<com.nendo.argosy.data.remote.romm.RomMSave>): String? {
        if (!asksBeforeReplacing) return null
        val path = (lookupSystemSave(game, emulatorId) as? SaveLookup.Found)?.path ?: return null
        val hash = saveCacheManager.get().calculateLocalSaveHash(path, game.id, emulatorId) ?: return null
        val isKnown = apiClient.get().getCapabilities().trustsServerHash && serverSaves.any { it.contentHash == hash }
        return path.takeIf { !isKnown && awaitsChoice(game.id, syncPreferencesRepository.getRommUserId(), setOf(hash)) }
    }

    private suspend fun holdsUntrackedLocalSave(entity: SaveSyncEntity, game: GameEntity): Boolean {
        if (entity.lastUploadedHash != null || entity.localContentHash != null) return false
        if (activeSaveRepository.getActiveRow(entity.gameId) != null) return false
        val path = when (val lookup = lookupSystemSave(game, entity.emulatorId)) {
            is SaveLookup.Found -> lookup.path
            SaveLookup.Absent -> return false
            is SaveLookup.Unreadable -> return true
        }
        return saveCacheManager.get().probeLocalSave(path, entity.gameId, entity.emulatorId) !is SaveCacheManager.LocalSaveProbe.Absent
    }

    private suspend fun holdsUnsentChange(row: SaveSyncEntity, path: String, ownerUserId: Long?): Boolean {
        val transferredForms = setOfNotNull(row.lastUploadedHash, row.localContentHash)
        if (transferredForms.isEmpty() && !asksBeforeReplacing || !fileAccessLayer.exists(path)) return false
        val liveHash = saveCacheManager.get().calculateLocalSaveHash(path, row.gameId, row.emulatorId) ?: return false
        if (liveHash in transferredForms) return false
        return transferredForms.isNotEmpty() || awaitsChoice(row.gameId, ownerUserId, setOf(liveHash))
    }

    suspend fun forceSaveCheck(): ForceSaveCheckResult = withContext(Dispatchers.IO) {
        val prefs = userPreferencesRepository.preferences.first()
        if (!prefs.saveSyncEnabled) return@withContext ForceSaveCheckResult(0, 0, "Save sync disabled")

        val ownerUserId = syncPreferencesRepository.getRommUserId()
        val client = apiClient.get()
        val downloadedIds = gameDao.getDownloadedRommGameIds()
        val downloadedGames = gameDao.getByIdsChunked(downloadedIds)
        var inspected = 0
        var queued = 0

        for (game in downloadedGames) {
            val rommId = game.rommId ?: continue
            val emulatorId = client.resolveEmulatorForGame(game) ?: continue
            val romBaseName = game.localPath?.let { File(it).nameWithoutExtension }
            val heldHashByRow = saveSyncDao.getByGame(game.id, ownerUserId).associate { it.id to it.lastUploadedHash }
            val serverSaves = try {
                client.checkSavesForGame(game.id, rommId)
            } catch (e: SaveInventoryUnavailableException) {
                Logger.warn(TAG, "[SaveSync] RECONCILE gameId=${game.id} | Server saves unavailable, skipping: ${e.message}")
                continue
            }
            if (serverSaves.isEmpty()) continue
            inspected++

            val firstTimeForGame = heldHashByRow.isEmpty()

            val latestPerChannel = serverSaves
                .filter { !SaveSyncApiClient.isStateShapedSave(it) }
                .groupBy { save -> SaveSyncApiClient.resolveServerChannelName(save, romBaseName) }
                .mapValues { (_, saves) ->
                    saves.maxByOrNull { SaveSyncApiClient.parseTimestamp(it.updatedAt) }
                }
                .values
                .filterNotNull()

            for (latest in latestPerChannel) {
                val channelName = SaveSyncApiClient.resolveServerChannelName(latest, romBaseName)
                val syncKey = SaveSyncApiClient.syncKeyOf(channelName)
                val existing = saveSyncDao.getByGameEmulatorAndChannel(game.id, emulatorId, syncKey, ownerUserId)
                if (hasOpenChoice(existing)) continue
                val serverTime = SaveSyncApiClient.parseTimestamp(latest.updatedAt)
                val localPresent = existing?.localSavePath?.let { File(it).exists() } == true
                if (existing != null && localPresent) {
                    val heldHash = heldHashByRow[existing.id]
                    val hashKnown = heldHash != null && latest.contentHash != null
                    if (hashKnown) {
                        if (heldHash == latest.contentHash) continue
                    } else if (existing.rommSaveId == latest.id && existing.serverUpdatedAt == serverTime) {
                        continue
                    }
                }

                val isActiveChannel = channelName == null ||
                    channelName.equals(SaveSyncApiClient.AUTOSAVE_SLOT_NAME, ignoreCase = true) ||
                    channelName.equals(SaveSyncApiClient.DEFAULT_SAVE_NAME, ignoreCase = true)
                val wouldDownload = firstTimeForGame || isActiveChannel
                val currentPath = if (wouldDownload && asksBeforeReplacing) (lookupSystemSave(game, emulatorId) as? SaveLookup.Found)?.path else null
                val unsentPath = existing?.takeIf { wouldDownload }?.let { row ->
                    currentPath?.let { movedSaveToAskAbout(row, it, ownerUserId) }
                        ?: listOfNotNull(currentPath, row.localSavePath).distinct().firstOrNull { holdsUnsentChange(row, it, ownerUserId) }
                }
                val localMoved = unsentPath != null
                val status = when {
                    localMoved -> SaveSyncEntity.STATUS_CONFLICT
                    wouldDownload -> SaveSyncEntity.STATUS_SERVER_NEWER
                    else -> SaveSyncEntity.STATUS_SYNCED
                }
                if (localMoved) {
                    Logger.warn(
                        TAG,
                        "forceSaveCheck: gameId=${game.id} channel=$channelName changed on both sides; parking a conflict instead of overwriting the local save"
                    )
                }

                saveSyncDao.upsert(
                    SaveSyncEntity(
                        id = existing?.id ?: 0,
                        gameId = game.id,
                        rommId = rommId,
                        emulatorId = emulatorId,
                        channelName = syncKey,
                        rommSaveId = latest.id,
                        localSavePath = unsentPath ?: existing?.localSavePath,
                        localUpdatedAt = existing?.localUpdatedAt,
                        serverUpdatedAt = serverTime,
                        lastSyncedAt = existing?.lastSyncedAt,
                        syncStatus = status,
                        lastUploadedHash = existing?.lastUploadedHash,
                        localContentHash = existing?.localContentHash,
                        lastSyncDeviceId = existing?.lastSyncDeviceId,
                        lastSyncDeviceName = existing?.lastSyncDeviceName,
                        userSelectedRestorePoint = existing?.userSelectedRestorePoint ?: false,
                        userSelectedRestorePointAt = existing?.userSelectedRestorePointAt,
                        ownerUserId = existing?.ownerUserId ?: ownerUserId
                    )
                )
                if (status == SaveSyncEntity.STATUS_SERVER_NEWER) queued++
            }
        }
        val downloaded = downloadPendingServerSaves()
        Logger.info(TAG, "forceSaveCheck: inspected=$inspected queued=$queued downloaded=$downloaded")
        ForceSaveCheckResult(inspected = inspected, queued = queued, message = null, downloaded = downloaded)
    }

    data class ForceSaveCheckResult(
        val inspected: Int,
        val queued: Int,
        val message: String?,
        val downloaded: Int = 0
    )

    companion object {
        private const val TAG = "SaveSyncOrchestrator"
        private val STATE_CHANNEL_PATTERN = Regex("""^state_""", RegexOption.IGNORE_CASE)

        fun isStateChannel(channel: String): Boolean = STATE_CHANNEL_PATTERN.containsMatchIn(channel)
    }
}
