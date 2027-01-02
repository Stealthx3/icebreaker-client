package com.nendo.argosy.domain.usecase.save

import com.nendo.argosy.data.emulator.OpenSessionGuard
import com.nendo.argosy.data.emulator.SessionHold
import com.nendo.argosy.util.PlatformLog as Log
import com.nendo.argosy.data.emulator.EmulatorResolver
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.repository.SaveSyncResult
import com.nendo.argosy.domain.model.UnifiedSaveEntry
import javax.inject.Inject

/**
 * Why [RestoreCachedSaveUseCase] could not put a cached or server save back into play.
 */
sealed class RestoreCachedSaveFailureReason {
    data object GameNotFound : RestoreCachedSaveFailureReason()
    data object NoLocalCopy : RestoreCachedSaveFailureReason()
    data object SaveLocationUnresolved : RestoreCachedSaveFailureReason()
    data object ClearExistingSaveFailed : RestoreCachedSaveFailureReason()
    data object NoLocalCacheId : RestoreCachedSaveFailureReason()
    data object NoServerSaveId : RestoreCachedSaveFailureReason()
    data object RestoreFailed : RestoreCachedSaveFailureReason()
    data object StillSending : RestoreCachedSaveFailureReason()
    data class SessionOpen(val hold: SessionHold) : RestoreCachedSaveFailureReason()
    data class TwoFilesOnCard(val folder: String) : RestoreCachedSaveFailureReason()
}

class RestoreCachedSaveUseCase @Inject constructor(
    private val saveCacheManager: SaveCacheManager,
    private val saveSyncRepository: SaveSyncRepository,
    private val gameDao: GameDao,
    private val activeSaveRepository: com.nendo.argosy.data.repository.ActiveSaveRepository,
    private val emulatorResolver: EmulatorResolver,
    private val openSessions: OpenSessionGuard
) {
    private val TAG = "RestoreCachedSaveUseCase"

    sealed class Result {
        data object Restored : Result()
        data object RestoredAndSynced : Result()
        data class Error(val reason: RestoreCachedSaveFailureReason) : Result()
    }

    suspend operator fun invoke(
        entry: UnifiedSaveEntry,
        gameId: Long,
        emulatorId: String,
        syncToServer: Boolean
    ): Result {
        openSessions.holdOn(gameId)?.let { return Result.Error(RestoreCachedSaveFailureReason.SessionOpen(it)) }
        val restored = com.nendo.argosy.data.sync.SaveSendGate.answer(gameId) { restore(entry, gameId, emulatorId, syncToServer) }
        return if (restored is com.nendo.argosy.data.sync.Gated.Done) restored.value else Result.Error(RestoreCachedSaveFailureReason.StillSending)
    }

    private suspend fun restore(
        entry: UnifiedSaveEntry,
        gameId: Long,
        emulatorId: String,
        syncToServer: Boolean
    ): Result {
        val game = gameDao.getById(gameId)
            ?: return Result.Error(RestoreCachedSaveFailureReason.GameNotFound)
        if (game.localPath == null) {
            Log.d(TAG, "Skipping restore: game $gameId has no local ROM")
            return Result.Error(RestoreCachedSaveFailureReason.NoLocalCopy)
        }

        val emulatorPackage = emulatorResolver.getEmulatorPackageForGame(gameId, game.platformId, game.platformSlug)
        val coreName = saveSyncRepository.resolveCoreForGame(gameId)

        val targetPath = saveSyncRepository.discoverSavePath(
            emulatorId = emulatorId,
            gameTitle = game.title,
            platformSlug = game.platformSlug,
            romPath = game.localPath,
            cachedSaveId = game.saveId ?: game.titleId,
            coreName = coreName,
            emulatorPackage = emulatorPackage,
            gameId = gameId
        ) ?: saveSyncRepository.constructSavePath(
            emulatorId, game.title, game.platformSlug, game.localPath, coreName, game.saveId ?: game.titleId, gameId,
            folderShaped = entry.serverFileName?.endsWith(".zip", ignoreCase = true),
            emulatorPackage = emulatorPackage
        ) ?: return Result.Error(RestoreCachedSaveFailureReason.SaveLocationUnresolved)

        val restoredCacheId = when (entry.source) {
            UnifiedSaveEntry.Source.LOCAL,
            UnifiedSaveEntry.Source.BOTH -> {
                val localId = entry.localCacheId
                    ?: return Result.Error(RestoreCachedSaveFailureReason.NoLocalCacheId)
                localId.takeIf { canRestore(it) }
                    ?: entry.serverSaveId?.let { saveSyncRepository.downloadToCache(it, gameId, entry.channelName) }
                    ?: return Result.Error(RestoreCachedSaveFailureReason.RestoreFailed)
            }
            UnifiedSaveEntry.Source.SERVER -> {
                val serverSaveId = entry.serverSaveId
                    ?: return Result.Error(RestoreCachedSaveFailureReason.NoServerSaveId)
                saveSyncRepository.downloadToCache(serverSaveId, gameId, entry.channelName)
                    ?: return Result.Error(RestoreCachedSaveFailureReason.RestoreFailed)
            }
        }

        if (!canRestore(restoredCacheId)) {
            Log.w(TAG, "Version $restoredCacheId of game $gameId has no file of its own any more; leaving the save on disk")
            return Result.Error(RestoreCachedSaveFailureReason.RestoreFailed)
        }

        if (saveSyncRepository.holdsTwinnedCard(gameId) || saveCacheManager.belongsBesideCard(restoredCacheId, game, emulatorId, targetPath)) {
            val folder = saveCacheManager.writeBesideCard(restoredCacheId, targetPath, game.title)
                ?: return Result.Error(RestoreCachedSaveFailureReason.RestoreFailed)
            return Result.Error(RestoreCachedSaveFailureReason.TwoFilesOnCard(folder))
        }

        val hashBefore = saveCacheManager.calculateLocalSaveHash(targetPath, gameId, emulatorId)
        if (!saveCacheManager.protectBeforeOverwrite(gameId, emulatorId, targetPath)) {
            return Result.Error(RestoreCachedSaveFailureReason.ClearExistingSaveFailed)
        }

        val archiveRoots = saveCacheManager.archiveRootNames(restoredCacheId)
        if (!saveSyncRepository.clearSavesBeforeRestore(targetPath, game.platformSlug, game.saveId ?: game.titleId, archiveRoots)) {
            hashBefore?.let { saveSyncRepository.putBack(game, emulatorId, targetPath, it) }
            return Result.Error(RestoreCachedSaveFailureReason.ClearExistingSaveFailed)
        }

        if (!saveCacheManager.restoreSave(restoredCacheId, targetPath, emulatorId)) {
            hashBefore?.let { saveSyncRepository.putBack(game, emulatorId, targetPath, it) }
            return Result.Error(RestoreCachedSaveFailureReason.RestoreFailed)
        }

        val restoredContentHash = saveCacheManager.getCacheById(restoredCacheId)?.contentHash
            ?: saveCacheManager.calculateLocalSaveHash(targetPath, gameId, emulatorId)

        val targetChannel = entry.channelName
            ?: com.nendo.argosy.data.repository.SaveSyncApiClient.AUTOSAVE_SLOT_NAME
        activeSaveRepository.activateCache(gameId, restoredCacheId)

        if (game.rommId != null) {
            saveSyncRepository.markRestored(
                gameId = gameId,
                rommId = game.rommId,
                emulatorId = emulatorId,
                channelName = targetChannel,
                localPath = targetPath,
                rommSaveId = entry.serverSaveId,
                serverTimestamp = entry.timestamp,
                contentHash = restoredContentHash
            )
        }

        saveSyncRepository.takeBackAllBut(gameId, targetChannel, restoredCacheId)
        if (entry.serverSaveId != null) {
            saveSyncRepository.confirmOrQueueDeviceSync(gameId, entry.serverSaveId)
        }

        if (syncToServer && game.rommId != null) {
            return when (val uploadResult = saveSyncRepository.uploadSave(gameId, emulatorId, targetChannel)) {
                is SaveSyncResult.Success -> Result.RestoredAndSynced
                is SaveSyncResult.Error -> {
                    Log.w(TAG, "Restored but failed to sync: ${uploadResult.message}")
                    Result.Restored
                }
                else -> Result.Restored
            }
        }

        return Result.Restored
    }

    private suspend fun canRestore(cacheId: Long): Boolean =
        saveCacheManager.getCacheById(cacheId)?.let { saveCacheManager.isRestorable(it) } == true

    suspend fun clearActiveSave(gameId: Long, emulatorId: String): Boolean {
        val game = gameDao.getById(gameId) ?: return true
        if (game.localPath == null) return true
        val emulatorPackage = emulatorResolver.getEmulatorPackageForGame(
            gameId, game.platformId, game.platformSlug
        )
        val coreName = saveSyncRepository.resolveCoreForGame(gameId)
        val targetPath = saveSyncRepository.discoverSavePath(
            emulatorId = emulatorId,
            gameTitle = game.title,
            platformSlug = game.platformSlug,
            romPath = game.localPath,
            cachedSaveId = game.saveId ?: game.titleId,
            coreName = coreName,
            emulatorPackage = emulatorPackage,
            gameId = gameId
        ) ?: return true
        if (!saveCacheManager.protectBeforeOverwrite(gameId, emulatorId, targetPath)) return false
        return saveSyncRepository.clearSavesForTitle(targetPath, game.platformSlug, game.saveId ?: game.titleId)
    }
}
