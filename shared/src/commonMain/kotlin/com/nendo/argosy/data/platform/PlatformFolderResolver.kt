package com.nendo.argosy.data.platform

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
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.PlatformDao
import com.nendo.argosy.data.local.entity.PlatformEntity
import com.nendo.argosy.data.preferences.UserPreferencesRepository
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.flow.first
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where a platform's roms are written and looked for. Every answer is null or empty while no game
 * folder is set; nothing falls back to app storage.
 */
@Singleton
class PlatformFolderResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val platformDao: PlatformDao,
    private val gameDao: GameDao,
    private val preferencesRepository: UserPreferencesRepository
) {
    /**
     * App-private downloads folder. Read-only lookups search it; nothing writes to it.
     */
    val legacyAppDownloadsDir: File by lazy {
        File(context.getExternalFilesDir(null), "downloads")
    }

    val defaultStorageBase: File by lazy { defaultRomStorageBase() ?: legacyAppDownloadsDir }

    suspend fun storageBase(): File? =
        preferencesRepository.userPreferences.first().romStoragePath
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?: defaultRomStorageBase()

    suspend fun usesServerFolderNames(): Boolean =
        preferencesRepository.userPreferences.first().platformFoldersFromServer

    suspend fun downloadDirForPlatform(platformId: Long, fallbackSlug: String): File? {
        val base = storageBase() ?: return null
        return platformDownloadDir(
            platformDao.getById(platformId), fallbackSlug, base,
            platformDao.getAllPlatforms(), usesServerFolderNames()
        )
    }

    suspend fun sharedDirForPlatform(platform: PlatformEntity, useFsSlug: Boolean? = null): File? {
        val base = storageBase() ?: return null
        val name = platformFolderName(platform, platformDao.getAllPlatforms(), useFsSlug ?: usesServerFolderNames())
        return File(base, name)
    }

    suspend fun downloadDirForGame(gameId: Long, fallbackSlug: String): File? {
        val platformId = gameDao.getById(gameId)?.platformId
            ?: return storageBase()?.let { File(it, fallbackSlug) }
        return downloadDirForPlatform(platformId, fallbackSlug)
    }

    suspend fun romRootsForPlatform(platformId: Long, fallbackSlug: String): List<File> {
        val platform = platformDao.getById(platformId)
        val base = storageBase()
            ?: return platform?.customRomPath?.let { listOf(File(it)) }.orEmpty()
        if (platform == null) return listOf(File(base, fallbackSlug))
        return platformRomRoots(platform, base, platformDao.getAllPlatforms(), usesServerFolderNames())
    }

    suspend fun isPlatformRoot(dir: File, platformId: Long, fallbackSlug: String): Boolean {
        val target = runCatching { dir.canonicalFile }.getOrDefault(dir.absoluteFile)
        return romRootsForPlatform(platformId, fallbackSlug).any { root ->
            runCatching { root.canonicalFile }.getOrDefault(root.absoluteFile) == target
        }
    }
}
