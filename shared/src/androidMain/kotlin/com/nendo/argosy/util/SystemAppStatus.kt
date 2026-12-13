package com.nendo.argosy.util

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
import android.content.pm.ApplicationInfo
import com.nendo.argosy.data.model.RootScript
import java.io.File

enum class SystemAppState { ORDINARY, SYSTEMIZED, PART_OF_SYSTEM }

object SystemAppStatus {
    private const val SYSTEMIZED_DIR = "/system/app/Argosy"

    fun state(context: Context): SystemAppState = when {
        context.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0 -> SystemAppState.ORDINARY
        File(SYSTEMIZED_DIR).isDirectory -> SystemAppState.SYSTEMIZED
        else -> SystemAppState.PART_OF_SYSTEM
    }

    /**
     * The root script the system-app row runs, or null when Argosy ships inside this device's
     * system image and neither script applies.
     */
    fun systemAppScript(context: Context): RootScript? = when (state(context)) {
        SystemAppState.ORDINARY -> RootScript.SYSTEMIZE
        SystemAppState.SYSTEMIZED -> RootScript.UNSYSTEMIZE
        SystemAppState.PART_OF_SYSTEM -> null
    }
}
