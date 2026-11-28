package com.nendo.argosy.data.emulator

import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.PendingSyncQueueDao
import com.nendo.argosy.data.local.entity.PendingSyncQueueEntity
import com.nendo.argosy.data.local.entity.SyncPriority
import com.nendo.argosy.data.local.entity.SyncType
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.remote.romm.RomMConnectionManager
import com.nendo.argosy.data.repository.ScreenshotUploader
import com.nendo.argosy.data.sync.PendingScreenshotStore
import com.nendo.argosy.data.sync.ScreenshotPayload
import com.nendo.argosy.data.sync.ScreenshotUploadLedger
import com.nendo.argosy.data.sync.SyncPayloadCodec
import com.nendo.argosy.di.ApplicationContext
import com.nendo.argosy.platform.PlatformContext
import com.nendo.argosy.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Queues the screenshots a desktop emulator wrote during a session for upload against that
 * session's game: images in the emulator's catalog [LinuxEmulator.screenshotDirs] modified between
 * the session's start and end. Uses the same queue, ledger and private copies as Android.
 */
@Singleton
class DesktopSessionScreenshots @Inject constructor(
    @ApplicationContext private val context: PlatformContext,
    private val gameDao: GameDao,
    private val pendingSyncQueueDao: PendingSyncQueueDao,
    private val payloadCodec: SyncPayloadCodec,
    private val syncPreferencesRepository: SyncPreferencesRepository,
    private val connectionManager: dagger.Lazy<RomMConnectionManager>,
    private val ledger: ScreenshotUploadLedger,
    private val emulatorDetector: EmulatorDetector,
) {
    suspend fun queue(gameId: Long, emulatorPackage: String, sessionStart: Instant, sessionEnd: Instant): Int =
        withContext(Dispatchers.IO) {
            val prefs = syncPreferencesRepository.preferences.first()
            if (!prefs.uploadScreenshotsEnabled) return@withContext 0
            val connection = connectionManager.get()
            if (connection.isConnected() && !connection.getCapabilities().supportsScreenshotUpload) return@withContext 0
            val game = gameDao.getById(gameId) ?: return@withContext 0
            val rommId = game.rommId ?: return@withContext 0
            val folders = screenshotFolders(emulatorPackage, game.localPath)
            if (folders.isEmpty()) return@withContext 0
            val window = sessionStart.toEpochMilli()..(sessionEnd.toEpochMilli() + WRITE_GRACE_MS)
            val candidates = folders.flatMap { imagesIn(File(it), window) }.distinctBy { it.absolutePath }
            if (candidates.isEmpty()) return@withContext 0

            val alreadyQueued = pendingSyncQueueDao.getByGameId(gameId)
                .filter { it.syncType == SyncType.SCREENSHOT }
                .mapNotNull { payloadCodec.decodeScreenshot(it.payloadJson)?.sourcePath }
                .toSet()
            var queued = 0
            for (source in candidates) {
                if (source.absolutePath in alreadyQueued) continue
                if (ledger.contains(prefs.rommUserId, rommId, source.absolutePath, source.lastModified())) continue
                val copy = copyToPending(source) ?: continue
                pendingSyncQueueDao.insert(
                    PendingSyncQueueEntity(
                        gameId = gameId,
                        rommId = rommId,
                        syncType = SyncType.SCREENSHOT,
                        priority = SyncPriority.PROPERTY,
                        payloadJson = payloadCodec.encode(
                            ScreenshotPayload(
                                localPath = copy.absolutePath,
                                sourcePath = source.absolutePath,
                                sourceModifiedAt = source.lastModified()
                            )
                        ),
                        ownerUserId = prefs.rommUserId
                    )
                )
                queued++
            }
            Logger.info(TAG, "Queued $queued of ${candidates.size} session screenshots for gameId=$gameId rommId=$rommId")
            queued
        }

    fun screenshotFolders(emulatorPackage: String, gamePath: String?): List<String> {
        val def = emulatorDetector.getByPackage(emulatorPackage) ?: return emptyList()
        val linux = LinuxEmulators.byId(def.id) ?: return emptyList()
        return expandFolders(linux.screenshotDirs, System.getProperty("user.home"), gamePath)
    }

    private fun imagesIn(folder: File, window: LongRange): List<File> {
        if (!folder.isDirectory) return emptyList()
        return folder.walkTopDown().maxDepth(MAX_DEPTH).filter { file ->
            file.isFile &&
                file.length() > 0 &&
                file.lastModified() in window &&
                file.extension.lowercase() in ScreenshotUploader.MIME_BY_EXTENSION
        }.toList()
    }

    private fun copyToPending(source: File): File? {
        val slot = PendingScreenshotStore.slotFor(context, source.absolutePath, source.lastModified())
        val target = File(slot, source.name)
        return try {
            slot.mkdirs()
            source.copyTo(target, overwrite = true)
            target.takeIf { it.length() > 0 } ?: run {
                PendingScreenshotStore.discard(context, target)
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.warn(TAG, "Could not copy screenshot ${source.name}; a later session retries it", e)
            PendingScreenshotStore.discard(context, target)
            null
        }
    }

    companion object {
        private const val TAG = "DesktopSessionScreenshots"
        private const val WRITE_GRACE_MS = 10_000L
        private const val MAX_DEPTH = 2
        const val GAME_FOLDER = "{game_dir}"

        fun expandFolders(templates: List<String>, home: String, gamePath: String?): List<String> =
            templates.mapNotNull { template ->
                when {
                    template == GAME_FOLDER -> gamePath?.let { File(it).parent }
                    template.startsWith("~/") -> home + template.substring(1)
                    template.startsWith("/") -> template
                    else -> null
                }
            }.distinct()
    }
}
