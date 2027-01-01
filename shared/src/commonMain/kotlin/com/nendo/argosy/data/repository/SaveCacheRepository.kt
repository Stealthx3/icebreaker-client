package com.nendo.argosy.data.repository

import com.nendo.argosy.platform.PlatformContext as Context
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.versionName
import com.nendo.argosy.platform.assets
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.platform.withTransaction
import com.nendo.argosy.data.local.ALauncherDatabase
import com.nendo.argosy.data.local.dao.PendingConflictDao
import com.nendo.argosy.data.local.dao.PendingSyncQueueDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.dao.StateCacheDao
import com.nendo.argosy.data.local.dao.StateTombstoneDao
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.preferences.SessionStateStore
import com.nendo.argosy.data.storage.StorageAttributionRepository
import com.nendo.argosy.data.storage.StorageCategory
import com.nendo.argosy.util.AppPaths
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class SaveCacheCounts(
    val saveCacheCount: Int,
    val stateCacheCount: Int,
    val pathCacheCount: Int
)

data class PendingSyncCounts(
    val pendingUploads: Int,
    val pendingDownloads: Int
) {
    val total: Int get() = pendingUploads + pendingDownloads
}

@Singleton
class SaveCacheRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: ALauncherDatabase,
    private val saveCacheDao: SaveCacheDao,
    private val stateCacheDao: StateCacheDao,
    private val saveSyncDao: SaveSyncDao,
    private val pendingSyncQueueDao: PendingSyncQueueDao,
    private val stateTombstoneDao: StateTombstoneDao,
    private val pendingConflictDao: PendingConflictDao,
    private val attributionRepository: StorageAttributionRepository,
    private val saveCacheManager: SaveCacheManager,
    private val stateCacheManager: StateCacheManager,
    private val serverInventory: ServerInventoryReader
) {
    private val sessionStateStore by lazy { SessionStateStore(context) }

    suspend fun getCounts(): SaveCacheCounts = withContext(Dispatchers.IO) {
        SaveCacheCounts(
            saveCacheCount = saveCacheDao.count(),
            stateCacheCount = stateCacheDao.count(),
            pathCacheCount = saveSyncDao.countWithPaths()
        )
    }

    suspend fun getPendingSyncCounts(): PendingSyncCounts = withContext(Dispatchers.IO) {
        PendingSyncCounts(
            pendingUploads = saveCacheDao.countNeedingRemoteSync(),
            pendingDownloads = saveSyncDao.countByStatus(SaveSyncEntity.STATUS_SERVER_NEWER)
        )
    }

    suspend fun pendingUploadsOnPlatform(platformId: Long): Int = withContext(Dispatchers.IO) {
        saveCacheDao.countNeedingRemoteSyncOnPlatform(platformId)
    }

    /**
     * Removes the kept saves and states RomM confirms it holds, and everything about them when none
     * is left. Returns what stayed, or null when a game is running and nothing was removed.
     */
    suspend fun resetSaveCache(): KeptVersions? =
        removeVersionsOnServer((saveCacheDao.getAllGameIds() + stateCacheDao.getAllGameIds()).distinct()) { gameId, onServer ->
            saveCacheManager.deleteVersionsOnServer(gameId, onServer.saveHashes)
        }?.also { if (saveCacheDao.count() + stateCacheDao.count() == 0) forgetEverything() }

    /**
     * Like [resetSaveCache], for save states alone.
     */
    suspend fun resetStateCache(): KeptVersions? = removeVersionsOnServer(stateCacheDao.getAllGameIds()) { _, _ -> 0 }

    private suspend fun removeVersionsOnServer(
        gameIds: List<Long>,
        removeSaves: suspend (Long, ServerInventory) -> Int
    ): KeptVersions? = withContext(Dispatchers.IO) {
        if (sessionStateStore.hasActiveSession()) return@withContext null
        var kept = KeptVersions()
        for (gameId in gameIds) {
            val onServer = if (kept.serverAnswered) serverInventory.read(gameId) else ServerInventory.UNKNOWN
            kept += KeptVersions(
                saves = removeSaves(gameId, onServer),
                states = stateCacheManager.deleteStatesOnServer(gameId, onServer.stateSizes),
                serverAnswered = onServer.isComplete
            )
        }
        attributionRepository.markDirty(StorageCategory.SAVE_STATE_CACHE)
        kept
    }

    private suspend fun forgetEverything() {
        database.withTransaction {
            pendingSyncQueueDao.deleteAll()
            stateTombstoneDao.deleteAll()
            pendingConflictDao.deleteAll()
        }
        listOf(AppPaths.saveCacheDir(context.filesDir), AppPaths.stateCacheDir(context.filesDir)).forEach {
            it.deleteRecursively()
            it.mkdirs()
        }
    }

    suspend fun clearPathCache() = withContext(Dispatchers.IO) {
        saveSyncDao.clearAllPaths()
    }
}
