package com.nendo.argosy.domain.usecase.game

import com.nendo.argosy.data.download.ZipExtractor
import com.nendo.argosy.data.emulator.OpenSessionGuard
import com.nendo.argosy.data.emulator.SessionHold
import com.nendo.argosy.data.local.dao.DownloadQueueDao
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.GameDiscDao
import com.nendo.argosy.data.local.dao.GameFileDao
import com.nendo.argosy.data.local.dao.OrphanedFileDao
import com.nendo.argosy.data.local.dao.PendingSyncQueueDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.OrphanedFileEntity
import com.nendo.argosy.data.local.entity.SyncType
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.music.MusicDirectoryManager
import com.nendo.argosy.data.platform.PlatformDefinitions
import com.nendo.argosy.data.repository.DeletionRefusal
import com.nendo.argosy.data.repository.GameRepository
import com.nendo.argosy.data.repository.KeptVersions
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncOrchestrator
import com.nendo.argosy.data.repository.ServerInventoryReader
import com.nendo.argosy.data.repository.SteamRepository
import com.nendo.argosy.data.repository.SteamResult
import com.nendo.argosy.data.repository.UncopiedSave
import com.nendo.argosy.data.storage.StorageAttributionRepository
import com.nendo.argosy.data.storage.StorageCategory
import com.nendo.argosy.data.sync.Gated
import com.nendo.argosy.data.sync.SaveSendGate
import com.nendo.argosy.data.sync.SyncPayloadCodec
import com.nendo.argosy.util.DiscSheets
import com.nendo.argosy.util.FileNames
import com.nendo.argosy.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

private const val TAG = "DeleteGameUseCase"

/**
 * How many games lost their files, and the names of those left as they were.
 */
data class RemovedFiles(val removed: Int, val left: List<String>)

class DeleteGameUseCase @Inject constructor(
    private val gameDao: GameDao,
    private val gameRepository: GameRepository,
    private val downloadQueueDao: DownloadQueueDao,
    private val gameFileDao: GameFileDao,
    private val gameDiscDao: GameDiscDao,
    private val saveCacheManager: SaveCacheManager,
    private val stateCacheManager: com.nendo.argosy.data.repository.StateCacheManager,
    private val saveSyncDao: SaveSyncDao,
    private val pendingSyncQueueDao: PendingSyncQueueDao,
    private val orphanedFileDao: OrphanedFileDao,
    private val steamRepository: SteamRepository,
    private val payloadCodec: SyncPayloadCodec,
    private val musicDirectoryManager: MusicDirectoryManager,
    private val attributionRepository: StorageAttributionRepository,
    private val serverInventory: ServerInventoryReader,
    private val openSessions: OpenSessionGuard,
    private val saveSync: dagger.Lazy<SaveSyncOrchestrator>
) {
    /**
     * Returns the saves and states that stay on this computer, or null when there was nothing to
     * delete. With [KeptVersions.refusal] set, nothing was touched.
     */
    suspend operator fun invoke(gameId: Long): KeptVersions? {
        val game = gameDao.getById(gameId) ?: return null

        if (game.source == GameSource.STEAM) {
            return KeptVersions().takeIf { deleteSteamGame(game.steamAppId) }
        }

        val path = game.localPath ?: return null
        val platformFolder = gameRepository.getDownloadDirForPlatformId(game.platformId)

        val gameFolder = withContext(Dispatchers.IO) { folderDeletedWith(File(path), platformFolder) }
        refusalFor(game, gameFolder)?.let { return it }

        withContext(NonCancellable) { deleteFiles(game, path, gameFolder, platformFolder) }

        val onServer = serverInventory.read(gameId)
        if (gameDao.getById(gameId)?.localPath != null) {
            Logger.info(TAG, "Game $gameId was downloaded again meanwhile, its saves and states stay as they are")
            return KeptVersions()
        }
        val kept = KeptVersions(
            saves = saveCacheManager.deleteVersionsOnServer(gameId, onServer.saveHashes),
            states = stateCacheManager.deleteStatesOnServer(gameId, onServer.states),
            serverAnswered = onServer.isComplete
        )
        if (!kept.isEmpty) {
            Logger.info(TAG, "Kept ${kept.saves} saves and ${kept.states} states without a confirmed copy on RomM for game $gameId | answered=${kept.serverAnswered}")
        }

        attributionRepository.markDirty(StorageCategory.SAVE_STATE_CACHE)
        Logger.debug(TAG, "Deleted local file and confirmed saves and states for game $gameId")
        return kept
    }

    /**
     * Deletes the files the games of a platform are launched from and leaves every version and
     * everything beside the files. A game that runs, or whose save would go without a copy, is left.
     */
    suspend fun removeLocalFiles(platformId: Long): RemovedFiles {
        var removed = 0
        val left = mutableListOf<String>()
        for (game in gameRepository.downloadedGames(platformId)) {
            val path = game.localPath ?: continue
            val leftAs = try {
                removeLocalFile(game, File(path))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.error(TAG, "Could not remove the files of game ${game.id}", e)
                game.title
            }
            if (leftAs == null) removed++ else left += leftAs
        }
        Logger.info(TAG, "Removed the files of $removed games on platform $platformId, left ${left.size}")
        return RemovedFiles(removed, left)
    }

    private suspend fun removeLocalFile(game: GameEntity, file: File): String? {
        val folder = withContext(Dispatchers.IO) { file.takeIf { it.isDirectory } }
        refusalFor(game, folder)?.let { return it.uncopied?.label ?: game.title }
        return withContext(NonCancellable) {
            handBackWaitingUploads(game.id)
            if (gameRepository.deleteLocalFile(game)) null else game.title
        }
    }

    private suspend fun refusalFor(game: GameEntity, deletedFolder: File?): KeptVersions? {
        openSessions.holdOn(game.id)?.let { return KeptVersions(refusal = it.asRefusal()) }
        if (deletedFolder == null) return null
        val files = saveSync.get().uncopiedSavesIn(deletedFolder, game.id)
        if (files.isEmpty()) return null
        Logger.warn(TAG, "Saves of game ${game.id} in $deletedFolder have no copy, deleting nothing: ${files.joinToString { it.name }}")
        return KeptVersions(refusal = DeletionRefusal.SAVE_NOT_KEPT, uncopied = UncopiedSave(game.title, files.map { it.name }))
    }

    private suspend fun deleteFiles(game: GameEntity, path: String, gameFolder: File?, platformFolder: File) {
        handBackWaitingUploads(game.id)
        downloadQueueDao.deleteByGameId(game.id)
        val musicDirPrefix = musicDirectoryManager.resolveMusicDir().absolutePath + File.separator
        val sharedAddonPaths = gameFileDao.getFilesForGame(game.id)
            .mapNotNull { it.localPath }
            .filterNot { it.startsWith(musicDirPrefix) }
            .filter { File(it).parentFile?.name?.lowercase() == ZipExtractor.EXTCONTENT_FOLDER }
        val discs = gameDiscDao.getDiscsForGame(game.id).filter { it.localPath != null }

        withContext(Dispatchers.IO) {
            deleteRecordedFiles(sharedAddonPaths, platformFolder)
            deleteRecordedFiles(discs.mapNotNull { it.localPath }, platformFolder)
            try {
                val file = File(path)
                if (!file.exists()) return@withContext

                val deleted = if (file.isDirectory) {
                    if (!FileNames.isWithin(platformFolder, file)) {
                        file.deleteRecursively()
                    } else {
                        Logger.warn(TAG, "Refusing to delete folder $path: it holds the platform folder ${platformFolder.path}")
                        false
                    }
                } else {
                    if (gameFolder != null) {
                        gameFolder.deleteRecursively()
                    } else {
                        deleteDiscCompanions(file, game.platformSlug)
                        file.delete()
                    }
                }

                if (!deleted) {
                    Logger.warn(TAG, "Failed to delete $path, adding to orphan index")
                    orphanedFileDao.insert(OrphanedFileEntity(path = path))
                }
            } catch (e: Exception) {
                Logger.warn(TAG, "Error deleting file $path: ${e.message}")
                orphanedFileDao.insert(OrphanedFileEntity(path = path))
            }
        }

        gameRepository.clearLocalPath(game.id)
        gameFileDao.clearLocalPathsByGameIdExcludingPrefix(game.id, musicDirPrefix)
        discs.forEach { gameDiscDao.clearLocalPath(it.id) }
        saveSyncDao.deleteByGame(game.id)
        deleteQueuedScreenshotFiles(game.id)
        pendingSyncQueueDao.deleteAllButType(game.id, SyncType.SAVE_FILE)
        attributionRepository.markDirty(StorageCategory.GAMES)
    }

    private fun deleteRecordedFiles(paths: List<String>, platformFolder: File) {
        if (paths.isEmpty()) return
        for (path in paths) {
            val file = File(path)
            val parent = file.parentFile ?: continue
            if (!runCatching { FileNames.isWithin(parent, platformFolder) }.getOrDefault(false)) continue
            if (file.isFile && !file.delete()) {
                Logger.warn(TAG, "Failed to delete ${file.name}")
            }
        }
    }

    private suspend fun deleteDiscCompanions(launchFile: File, platformSlug: String) {
        if (!DiscSheets.isLoader(launchFile.name)) return
        val romExtensions = PlatformDefinitions.definitionFor(platformSlug)?.extensions ?: return
        for (companion in DiscSheets.companions(launchFile, romExtensions)) {
            if (!companion.delete()) {
                Logger.warn(TAG, "Failed to delete disc track ${companion.name}, adding to orphan index")
                orphanedFileDao.insert(OrphanedFileEntity(path = companion.absolutePath))
            }
        }
    }

    private fun folderDeletedWith(file: File, platformFolder: File): File? =
        if (file.isDirectory) {
            file.takeUnless { FileNames.isWithin(platformFolder, it) }
        } else {
            file.parentFile?.takeIf { FileNames.isInside(it, platformFolder) }
        }

    private suspend fun handBackWaitingUploads(gameId: Long) {
        val handBack = suspend {
            val rows = pendingSyncQueueDao.getByGameId(gameId).filter { it.syncType == SyncType.SAVE_FILE }
            val versions = rows.mapNotNull { row ->
                val payload = payloadCodec.decodeSaveFile(row.payloadJson)
                if (row.cacheId == null && payload == null) return@mapNotNull null
                saveCacheManager.versionToSend(gameId, row.cacheId, payload?.channelName, row.ownerUserId)
            }
            pendingSyncQueueDao.handBackToVersions(rows.map { it.id }, versions)
        }
        if (SaveSendGate.answer(gameId, block = handBack) is Gated.Busy) handBack()
    }

    private fun SessionHold.asRefusal(): DeletionRefusal = when (this) {
        SessionHold.PLAYING -> DeletionRefusal.GAME_RUNNING
        SessionHold.SAVE_NOT_FILED -> DeletionRefusal.SAVE_NOT_FILED
    }

    private suspend fun deleteQueuedScreenshotFiles(gameId: Long) {
        val rows = pendingSyncQueueDao.getByGameId(gameId)
            .filter { it.syncType == SyncType.SCREENSHOT }
        if (rows.isEmpty()) return
        withContext(Dispatchers.IO) {
            rows.forEach { row ->
                payloadCodec.decodeScreenshot(row.payloadJson)?.let { File(it.localPath).delete() }
            }
        }
    }

    /**
     * Drops a Steam game from the library, files included. Deleting a download is
     * [invoke]; this is the only path that discards the row.
     */
    suspend fun removeFromLibrary(gameId: Long): Boolean {
        val game = gameDao.getById(gameId) ?: return false
        if (game.source != GameSource.STEAM) return false
        val steamAppId = game.steamAppId ?: run {
            Logger.warn(TAG, "Cannot remove Steam game without steamAppId")
            return false
        }
        return when (val result = steamRepository.removeGame(steamAppId)) {
            is SteamResult.Success -> {
                Logger.debug(TAG, "Removed Steam game $steamAppId from library")
                true
            }
            is SteamResult.Error -> {
                Logger.warn(TAG, "Failed to remove Steam game: ${result.message}")
                false
            }
        }
    }

    private suspend fun deleteSteamGame(steamAppId: Long?): Boolean {
        if (steamAppId == null) {
            Logger.warn(TAG, "Cannot uninstall Steam game without steamAppId")
            return false
        }
        val result = steamRepository.uninstallGame(steamAppId)
        return when (result) {
            is SteamResult.Success -> {
                Logger.debug(TAG, "Uninstalled Steam game $steamAppId")
                true
            }
            is SteamResult.Error -> {
                Logger.warn(TAG, "Failed to uninstall Steam game: ${result.message}")
                false
            }
        }
    }
}
