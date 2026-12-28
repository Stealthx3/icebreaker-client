package com.nendo.argosy.data.launcher

import com.nendo.argosy.data.preferences.StoragePreferencesRepository
import com.nendo.argosy.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
actual class SteamInstallReports @Inject constructor(
    private val storagePrefs: StoragePreferencesRepository
) {
    actual suspend fun launchersReporting(steamAppId: Long): List<String> = withContext(Dispatchers.IO) {
        val dirs = storagePrefs.preferences.first().gameNativeSyncDirs
        GameNativeSyncFolder.STEAM_INSTALL_MARKERS
            .filter { folder ->
                val dir = dirs[folder]?.let(::File) ?: return@filter false
                FrontendSyncMarkers.read(dir, folder)?.any { it.first.toLong() == steamAppId } == true
            }
            .map { it.launcherPackage }
            .distinct()
    }

    /**
     * The launchers whose live markers report a store game, read the same way as
     * [launchersReporting]. See [StoreInstallMatching.reports] for how a launcher other than the
     * row's [owner] is matched.
     */
    suspend fun storeReports(
        owner: StoreLauncher,
        ownerId: Long,
        title: String,
        store: StorePlatform
    ): List<StoreInstallReport> = withContext(Dispatchers.IO) {
        val dirs = storagePrefs.preferences.first().gameNativeSyncDirs
        val markers = StoreLauncher.entries.mapNotNull { launcher ->
            val dir = launcher.folderFor(store)?.let { dirs[it] }?.let(::File)?.takeIf { it.isDirectory }
                ?: return@mapNotNull null
            launcher.readMarkers(dir, store)?.let { launcher to it }
        }.toMap()
        StoreInstallMatching.reports(owner, ownerId, title, markers)
    }
}
