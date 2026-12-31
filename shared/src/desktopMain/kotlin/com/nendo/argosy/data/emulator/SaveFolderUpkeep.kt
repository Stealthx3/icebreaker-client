package com.nendo.argosy.data.emulator

import com.nendo.argosy.core.notification.NotificationDuration
import com.nendo.argosy.core.notification.NotificationManager
import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.core.notification.NotificationType
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.repository.ActiveSaveRepository
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncApiClient
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.storage.FileAccessLayer
import com.nendo.argosy.data.sync.SaveFolderEvent
import com.nendo.argosy.data.sync.SaveFolderEvents
import com.nendo.argosy.data.sync.SaveFolderGate
import com.nendo.argosy.platform.DesktopDirectories
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.util.Logger
import com.nendo.argosy.util.SafeCoroutineScope
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Keeps the folders saves go to right on this host: asks installed RetroArch cores for their names,
 * repairs what earlier versions misplaced once, and tells the player when a save cannot be placed.
 */
@Singleton
class SaveFolderUpkeep @Inject constructor(
    private val gameDao: GameDao,
    private val saveSyncRepository: dagger.Lazy<SaveSyncRepository>,
    private val fal: FileAccessLayer,
    private val notificationManager: NotificationManager,
    private val saveSyncDao: SaveSyncDao,
    private val saveCacheDao: SaveCacheDao,
    private val activeSaves: ActiveSaveRepository,
    private val saveCacheManager: dagger.Lazy<SaveCacheManager>,
    private val gciSaveHandler: com.nendo.argosy.data.sync.platform.GciSaveHandler
) {
    private val scope = SafeCoroutineScope(Dispatchers.IO, "SaveFolderUpkeep")
    private val marker get() = File(DesktopDirectories.data, "retroarch_folders_checked_v1")

    /**
     * Call before anything can sync: closes [SaveFolderGate] until the misplaced saves were looked at.
     */
    fun start() {
        SaveFolderGate.close()
        scope.launch { SaveFolderEvents.events.collect(::tell) }
        scope.launch {
            try {
                guarded {
                    gciSaveHandler.finishInterruptedSwap()
                    val firstCheck = DONE !in handledBefore()
                    if (!firstCheck) SaveFolderGate.open()
                    val before = coreNames()
                    RetroArchCoreNames.refresh(RetroArchHostLayout.coreDirectories())
                    if (firstCheck || coreNames() != before) repair()
                }
            } finally {
                SaveFolderGate.open()
            }
        }
    }

    private fun handledBefore(): Set<String> = marker.takeIf { it.isFile }?.readLines().orEmpty().toSet()

    private fun coreNames() = RetroArchCoreFolders.byCoreId.keys.associateWith(RetroArchHostLayout::coreFolderName)

    private suspend fun guarded(work: suspend () -> Unit) = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.error(TAG, "Save folder check failed", e)
    }

    private suspend fun repair() {
        val handled = handledBefore()
        val parser = RetroArchConfigParser(fal)
        val config = RetroArchHostLayout.configPaths("", emptyList()).map(::File).firstOrNull { it.isFile }
        val saveConfig = config?.let(parser::parseFile)
        val stateConfig = config?.let(parser::parseStateConfigFromFile)
        val saves = File(saveConfig?.savefileDirectory ?: RetroArchHostLayout.defaultDirectory("", "saves"))
        val states = File(stateConfig?.savestateDirectory ?: RetroArchHostLayout.defaultDirectory("", "states"))
        val savesSorted = saveConfig == null || (saveConfig.sortByCore && !saveConfig.sortByContentDirectory && !saveConfig.savefilesInContentDir)
        val statesSorted = stateConfig == null || (stateConfig.sortByCore && !stateConfig.sortByContentDirectory && !stateConfig.savestatesInContentDir)
        val gamesByContent = gameDao.getGamesWithLocalPathInfo()
            .mapNotNull { game -> game.localPath?.let { File(it).nameWithoutExtension to game } }
            .groupBy({ it.first }, { it.second })
        val report = RetroArchFolderRepair(
            coreFolderName = RetroArchHostLayout::coreFolderName,
            coreIds = RetroArchCoreFolders.byCoreId.keys,
            coreOfContent = { content ->
                gamesByContent[content]?.singleOrNull()?.let { game ->
                    saveSyncRepository.get().resolveCoreForGame(game.id) ?: SavePathRegistry.getRetroArchCore(game.platformSlug)
                }
            }
        ).repair(
            saves = if (savesSorted) saves else NOWHERE,
            states = if (statesSorted) states else NOWHERE,
            handled = handled
        )
        val settled = (report.copied + report.same + report.differing).map { it.old.path }
        val savesMayAppear = !saves.isDirectory && savesSorted && saveConfig?.savefileDirectory != null && saves.parentFile?.isDirectory != true
        val complete = report.failed == 0 && !savesMayAppear
        (report.copied + report.same).forEach { repoint(it) }
        report.differing.filter { it.old.extension.lowercase() in PRIMARY_SAVES }.forEach { pair ->
            gamesByContent[pair.old.nameWithoutExtension]?.singleOrNull()?.let { askAtLaunch(it.id, pair) }
        }
        marker.writeText((handled + settled + listOfNotNull(DONE.takeIf { complete })).joinToString("\n", postfix = "\n"))
        Logger.info(TAG, "RetroArch folders checked | copied=${report.copied.size}, differing=${report.differing.size}, failed=${report.failed}")
        if (report.copied.isNotEmpty() || report.differing.isNotEmpty()) {
            notificationManager.show(
                title = NotificationText.Res(R.string.notif_save_folders_checked_title),
                subtitle = NotificationText.Res(R.string.notif_save_folders_checked_message, listOf(report.copied.size, report.differing.size)),
                type = NotificationType.INFO,
                duration = NotificationDuration.LONG,
                key = "save-folders"
            )
        }
    }

    /**
     * Sync keeps a path per save; one that still names the old folder would be written there again.
     */
    private suspend fun repoint(pair: RetroArchFolderRepair.Pair) {
        saveSyncDao.getAllWithLocalPath(activeSaves.activeOwnerId())
            .filter { it.localSavePath == pair.old.path }
            .forEach { saveSyncDao.upsert(it.copy(localSavePath = pair.current.path)) }
    }

    /**
     * Opens a conflict between the save RetroArch has been using and the one left in the old folder,
     * which is offered as the RomM version it was downloaded from.
     */
    private suspend fun askAtLaunch(gameId: Long, pair: RetroArchFolderRepair.Pair) {
        val owner = activeSaves.activeOwnerId()
        val row = saveSyncDao.getByGame(gameId, owner)
            .firstOrNull { it.emulatorId.startsWith("retroarch") && SaveSyncApiClient.isAutosaveChannel(it.channelName) }
            ?: return
        val placed = saveCacheManager.get().calculateLocalSaveHash(pair.old.path, gameId, row.emulatorId)
            ?.let { hash -> saveCacheDao.getAllByGameAndHash(gameId, owner, hash).firstOrNull { it.rommSaveId != null } }
        placed?.let { saveCacheDao.setLocked(it.id, true) }
        saveSyncDao.upsert(
            row.copy(
                rommSaveId = placed?.rommSaveId ?: row.rommSaveId,
                serverUpdatedAt = placed?.cachedAt ?: row.serverUpdatedAt,
                localSavePath = pair.current.path,
                syncStatus = SaveSyncEntity.STATUS_CONFLICT
            )
        )
    }

    private fun tell(event: SaveFolderEvent) {
        val (title, message) = when (event) {
            is SaveFolderEvent.NotPlaced -> R.string.notif_save_not_placed_title to R.string.notif_save_not_placed_message
            is SaveFolderEvent.NotKept -> R.string.notif_save_not_placed_title to R.string.notif_save_not_kept_message
            is SaveFolderEvent.NotFetched -> R.string.notif_save_not_fetched_title to R.string.notif_save_not_fetched_message
            is SaveFolderEvent.SavedElsewhere -> R.string.notif_save_elsewhere_title to R.string.notif_save_elsewhere_message
        }
        notificationManager.show(
            title = NotificationText.Res(title),
            subtitle = NotificationText.Res(message, listOf(event.gameTitle)),
            type = NotificationType.ERROR,
            duration = NotificationDuration.LONG,
            key = "save-folder-${event.gameTitle}"
        )
    }

    private companion object {
        const val TAG = "SaveFolderUpkeep"
        val NOWHERE = File("/nonexistent")
        const val DONE = "done"
        val PRIMARY_SAVES = setOf("srm", "sav")
    }
}
