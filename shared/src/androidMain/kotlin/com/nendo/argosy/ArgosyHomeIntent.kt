package com.nendo.argosy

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
import com.nendo.argosy.platform.PlatformUri as Uri
import com.nendo.argosy.platform.authority
import com.nendo.argosy.platform.encodedPath
import com.nendo.argosy.platform.getQueryParameter
import com.nendo.argosy.platform.host
import com.nendo.argosy.platform.lastPathSegment
import com.nendo.argosy.platform.path
import com.nendo.argosy.platform.pathSegments
import com.nendo.argosy.platform.queryParameterNames
import com.nendo.argosy.platform.scheme

actual object ArgosyHomeIntent {
    const val EXTRA_OPEN_RUNNING = "com.nendo.argosy.extra.OPEN_RUNNING"
    actual const val RUNNING_DEEP_LINK_HOST = "running"
    actual const val GAME_DEEP_LINK_HOST = "game"

    fun create(context: Context, openRunning: Boolean = false): Intent =
        Intent(PlatformIntent.ACTION_MAIN)
            .addCategory(PlatformIntent.CATEGORY_HOME)
            .setPackage(context.packageName)
            .addFlags(PlatformIntent.FLAG_ACTIVITY_NEW_TASK or PlatformIntent.FLAG_ACTIVITY_NO_ANIMATION)
            .apply { if (openRunning) putExtra(EXTRA_OPEN_RUNNING, true) }

    fun gameDetail(context: Context, gameId: Long): Intent =
        Intent(
            PlatformIntent.ACTION_VIEW,
            Uri.Builder().scheme("argosy").authority(GAME_DEEP_LINK_HOST).appendPath(gameId.toString()).build()
        )
            .setPackage(context.packageName)
            .addFlags(PlatformIntent.FLAG_ACTIVITY_NEW_TASK or PlatformIntent.FLAG_ACTIVITY_NO_ANIMATION)

    fun runningDeepLinkOf(intent: Intent?): Uri? =
        if (intent?.getBooleanExtra(EXTRA_OPEN_RUNNING, false) == true) {
            Uri.Builder().scheme("argosy").authority(RUNNING_DEEP_LINK_HOST).build()
        } else {
            null
        }
}
