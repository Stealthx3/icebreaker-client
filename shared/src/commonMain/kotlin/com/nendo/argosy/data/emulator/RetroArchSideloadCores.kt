package com.nendo.argosy.data.emulator

import com.nendo.argosy.platform.PlatformContext as Context
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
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
import com.nendo.argosy.platform.PlatformIntentType as Intent
import com.nendo.argosy.platform.action
import com.nendo.argosy.platform.data
import com.nendo.argosy.platform.flags
import com.nendo.argosy.platform.putExtra
import com.nendo.argosy.platform.component
import com.nendo.argosy.platform.`package`
import com.nendo.argosy.platform.getStringExtra
import com.nendo.argosy.platform.className
import com.nendo.argosy.platform.PlatformIntent
import com.nendo.argosy.data.storage.FileAccessLayer
import com.nendo.argosy.libretro.LibretroCoreManager
import com.nendo.argosy.libretro.LibretroCoreRegistry
import com.nendo.argosy.util.Logger
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class SideloadCoreNotice(
    val coreName: String,
    val folder: String,
    val placed: Boolean,
    val retroArchPackage: String
)

@Singleton
class RetroArchSideloadCores @Inject constructor(
    @ApplicationContext private val context: Context,
    private val coreManager: LibretroCoreManager,
    private val configParser: RetroArchConfigParser,
    private val fileAccessLayer: FileAccessLayer,
    private val rootInstaller: RetroArchRootCoreInstaller
) {
    private val _notice = MutableStateFlow<SideloadCoreNotice?>(null)
    val notice: StateFlow<SideloadCoreNotice?> = _notice.asStateFlow()

    suspend fun stageIfSideloaded(retroArchPackage: String, coreId: String?) {
        if (coreId == null || !EmulatorRegistry.isSideloadedRetroArchCore(coreId)) return
        val coreInfo = LibretroCoreRegistry.getCoreById(coreId) ?: return
        val source = sourceFor(coreId)
        val installed = source != null && rootInstaller.isAvailable &&
            withContext(Dispatchers.IO) { rootInstaller.install(source, retroArchPackage, coreInfo.fileName) }
        if (installed) return
        val folder = withContext(Dispatchers.IO) { configParser.coreAssetsDirectory(retroArchPackage) }
        val placed = source != null && withContext(Dispatchers.IO) { place(source, coreInfo.fileName, folder) }
        _notice.value = SideloadCoreNotice(coreInfo.displayName, folder, placed, retroArchPackage)
    }

    fun dismiss() {
        _notice.value = null
    }

    fun openRetroArch() {
        val retroArchPackage = _notice.value?.retroArchPackage
        _notice.value = null
        val intent = retroArchPackage?.let { context.packageManager.getLaunchIntentForPackage(it) } ?: return
        context.startActivity(intent.addFlags(PlatformIntent.FLAG_ACTIVITY_NEW_TASK))
    }

    private suspend fun sourceFor(coreId: String): String? =
        coreManager.getCorePathForCoreId(coreId)
            ?: coreManager.downloadCoreById(coreId).getOrElse {
                Logger.warn(TAG, "Core $coreId could not be fetched for RetroArch", it)
                return null
            }.path

    private fun place(source: String, fileName: String, folder: String): Boolean {
        val dest = File(folder, fileName).path
        val folderReady = fileAccessLayer.exists(folder) || fileAccessLayer.mkdirs(folder)
        val copied = folderReady && fileAccessLayer.copyFile(source, dest)
        if (!copied) Logger.warn(TAG, "Core could not be copied to $dest")
        return copied
    }

    private companion object {
        const val TAG = "RetroArchSideloadCores"
    }
}
