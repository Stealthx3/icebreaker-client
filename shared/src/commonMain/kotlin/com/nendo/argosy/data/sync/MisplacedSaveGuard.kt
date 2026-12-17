package com.nendo.argosy.data.sync

import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.PendingConflictEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.emulator.HostSavePaths
import com.nendo.argosy.data.emulator.SavePathRegistry
import com.nendo.argosy.data.repository.ActiveSaveRepository
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncApiClient
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.repository.SaveSyncResult
import com.nendo.argosy.data.storage.FileAccessLayer
import com.nendo.argosy.util.Logger
import java.io.File
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Catches a session that never read the server save put in place for it: that save sits untouched
 * while the game wrote its own somewhere else. The new save is kept but not uploaded unasked.
 */
@Singleton
class MisplacedSaveGuard @Inject constructor(
    private val saveSyncDao: SaveSyncDao,
    private val saveCacheDao: SaveCacheDao,
    private val gameDao: com.nendo.argosy.data.local.dao.GameDao,
    private val activeSaveRepository: ActiveSaveRepository,
    private val fal: FileAccessLayer,
    private val saveCacheManager: dagger.Lazy<SaveCacheManager>,
    private val saveSyncRepository: dagger.Lazy<SaveSyncRepository>
) {
    /**
     * [isSyncable] is false for a save found only by the time it was written, in a folder sync does
     * not read: the player is told, and nothing is offered for upload.
     */
    data class Misplaced(val active: SaveCacheEntity, val writtenPath: String, val isSyncable: Boolean = true)

    suspend fun find(
        game: GameEntity,
        emulatorId: String,
        channelName: String?,
        savePath: String,
        sessionStart: Instant
    ): Misplaced? {
        if (game.rommId == null) return null
        val active = activeSaveRepository.getActiveRow(game.id)
            ?.takeIf { it.rommSaveId != null && it.emulatorId == emulatorId && !it.isHardcore }
            ?: return null
        val known = setOfNotNull(active.contentHash, active.identityHash)
        if (known.isEmpty()) return null
        val placed = PlacedSaves.pathOf(game.id)
            ?: saveSyncDao.getByGameEmulatorAndChannel(
                game.id, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), activeSaveRepository.activeOwnerId()
            )?.localSavePath
            ?: return null
        suspend fun untouched(path: String) =
            saveCacheManager.get().calculateLocalSaveHash(path, game.id, emulatorId) in known

        val written = when {
            !fal.exists(placed) || !untouched(placed) -> null
            placed != savePath -> savePath
            else -> writtenNear(savePath, sessionStart)
        }?.takeUnless { untouched(it) }
        val misplaced = written?.let { Misplaced(active, it) }
            ?: placed.takeIf { fal.exists(it) && untouched(it) }
                ?.let { writtenElsewhere(emulatorId, game.platformSlug, it, sessionStart) }
                ?.let { Misplaced(active, it, isSyncable = false) }
            ?: return null
        Logger.warn(TAG, "[SaveSync] SESSION gameId=${game.id} | Game did not use the save placed for it | placed=$placed, written=${misplaced.writtenPath}, syncable=${misplaced.isSyncable}, activeCacheId=${active.id}")
        return misplaced
    }

    /**
     * Keeps both saves and leaves the game's where it is. The returned conflict asks the player which
     * to continue from; unanswered, the next launch asks again.
     */
    suspend fun settle(
        game: GameEntity,
        emulatorId: String,
        channelName: String?,
        misplaced: Misplaced
    ): SaveSyncResult.Conflict? {
        val rommId = game.rommId ?: return null
        val cache = saveCacheManager.get()
        val active = misplaced.active
        val writtenAt = Instant.ofEpochMilli(fal.lastModified(misplaced.writtenPath))
        saveCacheDao.setLocked(active.id, true)
        val writtenHash = when (val kept = cache.cacheAsRollback(game.id, emulatorId, misplaced.writtenPath)) {
            is SaveCacheManager.CacheResult.Created -> cache.contentHashOf(kept.cacheId)
            is SaveCacheManager.CacheResult.Duplicate -> cache.contentHashOf(kept.cacheId)
            else -> null
        }
        val row = saveSyncRepository.get().createOrUpdateSyncEntity(
            gameId = game.id,
            rommId = rommId,
            emulatorId = emulatorId,
            localPath = misplaced.writtenPath,
            localUpdatedAt = writtenAt,
            channelName = channelName
        )
        saveSyncDao.getByGameEmulatorAndChannel(game.id, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), row.ownerUserId)
            ?.let { saveSyncDao.upsert(it.copy(syncStatus = SaveSyncEntity.STATUS_CONFLICT)) }
        return SaveSyncResult.Conflict(
            gameId = game.id,
            localTimestamp = writtenAt,
            serverTimestamp = active.cachedAt,
            serverSaveId = active.rommSaveId,
            localContentHash = writtenHash,
            serverContentHash = active.contentHash,
            isMisplaced = true
        )
    }

    /**
     * The player chose the save the game wrote: uploads it as the newest and makes it the active
     * version.
     */
    suspend fun continueFromWritten(conflict: PendingConflictEntity, emulatorId: String): SaveSyncResult {
        val cache = saveCacheManager.get()
        val path = writtenPath(conflict, emulatorId) ?: return SaveSyncResult.Error("No save path is known")
        val result = saveSyncRepository.get().uploadSave(
            gameId = conflict.gameId,
            emulatorId = emulatorId,
            channelName = conflict.slot,
            forceOverwrite = true,
            savePath = path
        )
        if (result is SaveSyncResult.Success) {
            val stored = cache.cacheCurrentSave(
                gameId = conflict.gameId,
                emulatorId = emulatorId,
                savePath = path,
                channelName = conflict.slot,
                needsRemoteSync = false
            )
            val id = when (stored) {
                is SaveCacheManager.CacheResult.Created -> stored.cacheId
                is SaveCacheManager.CacheResult.Duplicate -> stored.cacheId
                else -> null
            }
            if (id != null) {
                result.rommSaveId?.let { saveCacheDao.updateRommSaveId(id, it) }
                activeSaveRepository.activateCache(conflict.gameId, id)
                alignCoreFolder(conflict.gameId, emulatorId, path)
            }
        }
        return result
    }

    /**
     * The player chose the save from the server: it goes where the game really keeps its save.
     */
    suspend fun replaceWritten(conflict: PendingConflictEntity, emulatorId: String): SaveSyncResult {
        val path = writtenPath(conflict, emulatorId)
        val result = saveSyncRepository.get().downloadSave(
            gameId = conflict.gameId,
            emulatorId = emulatorId,
            channelName = conflict.slot,
            knownServerSaveId = conflict.rommSaveId,
            targetPath = path
        )
        if (result is SaveSyncResult.Success && path != null) alignCoreFolder(conflict.gameId, emulatorId, path)
        return result
    }

    private suspend fun writtenPath(conflict: PendingConflictEntity, emulatorId: String): String? =
        saveSyncDao.getByGameEmulatorAndChannel(
            conflict.gameId, emulatorId, SaveSyncApiClient.syncKeyOf(conflict.slot), activeSaveRepository.activeOwnerId()
        )?.localSavePath

    private suspend fun alignCoreFolder(gameId: Long, emulatorId: String, path: String) {
        gameDao.getById(gameId)?.let { saveSyncRepository.get().alignCoreFolder(it, emulatorId, path) }
    }

    private fun writtenNear(savePath: String, sessionStart: Instant): String? {
        val save = File(savePath)
        if (save.isDirectory) return null
        val since = sessionStart.toEpochMilli() - CLOCK_SLACK_MS
        return listOfNotNull(save.parentFile, save.parentFile?.parentFile).firstNotNullOfOrNull { root ->
            root.walkTopDown().maxDepth(SEARCH_DEPTH).take(SEARCH_LIMIT)
                .filter { it.isFile && it.name == save.name && it.path != save.path && it.lastModified() >= since }
                .maxByOrNull { it.lastModified() }
                ?.path
        }
    }

    private fun writtenElsewhere(emulatorId: String, platformSlug: String, placed: String, sessionStart: Instant): String? {
        val config = SavePathRegistry.getConfigForPlatform(emulatorId, platformSlug) ?: return null
        val since = sessionStart.toEpochMilli() - CLOCK_SLACK_MS
        return HostSavePaths.saveDirectories(config.emulatorId, config.defaultPaths)
            .map(::File)
            .filter { it.isDirectory && !placed.startsWith(it.path + "/") }
            .firstNotNullOfOrNull { root ->
                root.walkTopDown().maxDepth(ELSEWHERE_DEPTH).take(SEARCH_LIMIT)
                    .firstOrNull { it.isFile && it.lastModified() >= since }
                    ?.path
            }
    }

    companion object {
        const val REASON = "misplaced-save"
        private const val TAG = "MisplacedSaveGuard"
        private const val CLOCK_SLACK_MS = 2_000L
        private const val SEARCH_DEPTH = 2
        private const val ELSEWHERE_DEPTH = 8
        private const val SEARCH_LIMIT = 5_000
    }
}
