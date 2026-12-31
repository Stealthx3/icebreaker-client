package com.nendo.argosy.data.sync.platform

import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.storage.FileAccessLayer
import com.nendo.argosy.data.sync.SaveArchiver
import com.nendo.argosy.data.sync.SaveFolderEvent
import com.nendo.argosy.data.sync.SaveFolderEvents
import com.nendo.argosy.di.ApplicationContext
import com.nendo.argosy.platform.PlatformContext
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.util.AppPaths
import com.nendo.argosy.util.Logger
import java.io.File
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps a game's GameCube card files as a locked rollback version, which restores all of them
 * under their own names.
 */
@Singleton
class KeptGciFiles @Inject constructor(
    @ApplicationContext private val context: PlatformContext,
    private val fal: FileAccessLayer,
    private val saveArchiver: SaveArchiver,
    private val saveCacheDao: SaveCacheDao,
    private val gameDao: GameDao,
    private val syncPreferencesRepository: SyncPreferencesRepository
) {
    suspend fun keep(gameId: Long, emulatorId: String, paths: List<String>): Boolean {
        val owner = syncPreferencesRepository.getRommUserId()
        val base = AppPaths.saveCacheDir(context.filesDir)
        val relative = "${AppPaths.ownerCacheSegment(owner)}$gameId/gci_${UUID.randomUUID()}/$ARCHIVE_NAME"
        val archive = File(base, relative)
        return try {
            archive.parentFile?.mkdirs()
            if (!saveArchiver.zipFiles(paths.map { fal.getTransformedFile(it) }, archive) || !holdsAll(archive, paths)) {
                error("the copy is not complete")
            }
            val hash = saveArchiver.calculateZipHash(archive)
            val same = saveCacheDao.getAllByGameAndHash(gameId, owner, hash)
                .firstOrNull { it.isRollback && it.isLocked && File(base, it.cachePath).isFile }
            if (same != null) {
                archive.parentFile?.deleteRecursively()
                return true
            }
            saveCacheDao.insert(
                SaveCacheEntity(
                    gameId = gameId,
                    emulatorId = emulatorId,
                    cachedAt = Instant.now(),
                    saveSize = archive.length(),
                    cachePath = relative,
                    note = "Rollback",
                    isLocked = true,
                    contentHash = hash,
                    isRollback = true,
                    ownerUserId = owner,
                    saveFormat = SaveCacheEntity.FORMAT_NATIVE
                )
            )
            Logger.info(TAG, "Kept ${paths.size} GameCube file(s) of gameId=$gameId before replacing them | $relative")
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.error(TAG, "Could not keep the GameCube files of gameId=$gameId", e)
            archive.parentFile?.deleteRecursively()
            gameDao.getById(gameId)?.let { SaveFolderEvents.report(SaveFolderEvent.NotKept(it.title)) }
            false
        }
    }

    private fun holdsAll(archive: File, paths: List<String>): Boolean =
        java.util.zip.ZipFile(archive).use { zip ->
            paths.all { path ->
                val entry = zip.getEntry(File(path).name) ?: return@all false
                val held = fal.readBytes(path) ?: return@all false
                zip.getInputStream(entry).use { it.readBytes() }.contentEquals(held)
            }
        }

    private companion object {
        const val TAG = "KeptGciFiles"
        const val ARCHIVE_NAME = "save.zip"
    }
}
