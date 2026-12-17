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
import com.nendo.argosy.util.Logger
import com.nendo.argosy.util.RootShell
import com.nendo.argosy.di.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RetroArchRootCoreInstaller @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val isAvailable: Boolean get() = RootShell.isAvailable

    /**
     * Copies the core at [source] into the private `cores` folder of [retroArchPackage], owned by
     * that app and carrying its data folder's SELinux label, so RetroArch loads it like a core it
     * downloaded. Returns false when root is unavailable or any step fails.
     */
    fun install(source: String, retroArchPackage: String, fileName: String): Boolean {
        if (!RootShell.isAvailable) return false
        val appDir = RootShell.quote("/data/data/$retroArchPackage")
        val coresDir = RootShell.quote("/data/data/$retroArchPackage/cores")
        val dest = RootShell.quote("/data/data/$retroArchPackage/cores/$fileName")
        val script = """
            set -e
            uid=${'$'}(stat -c %u $appDir)
            label=${'$'}(stat -c %C $appDir)
            mkdir -p $coresDir
            cp ${RootShell.quote(source)} $dest
            chown ${'$'}uid:${'$'}uid $coresDir $dest
            chmod 600 $dest
            chcon "${'$'}label" $coresDir $dest
            test -s $dest
            ls -lZ $dest
        """.trimIndent()
        val result = RootShell.run(context, script)
        if (result?.succeeded == true) return true
        Logger.warn(TAG, "Core install into $retroArchPackage failed: exit=${result?.exitCode} ${result?.output}")
        return false
    }

    private companion object {
        const val TAG = "RetroArchRootCoreInstaller"
    }
}
