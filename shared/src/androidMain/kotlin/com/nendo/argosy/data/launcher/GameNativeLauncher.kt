package com.nendo.argosy.data.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.nendo.argosy.data.storage.AndroidDataAccessor

actual object GameNativeLauncher : SteamLauncher {
    override val packageName = "app.gamenative"
    override val displayName = "GameNative"
    actual override val registryId = "gamenative"
    override val supportsScanning = true

    override fun createLaunchIntent(steamAppId: Long): Intent = Intent().apply {
        component = ComponentName(packageName, "$packageName.MainActivity")
        action = "app.gamenative.LAUNCH_GAME"
        putExtra("app_id", steamAppId.toInt())
    }

    actual fun createCustomGameLaunchIntent(appId: Int): Intent =
        createSourcedLaunchIntent(appId, "CUSTOM_GAME")

    actual fun createSourcedLaunchIntent(appId: Int, gameSource: String): Intent = Intent().apply {
        component = ComponentName(packageName, "$packageName.MainActivity")
        action = "app.gamenative.LAUNCH_GAME"
        putExtra("app_id", appId)
        putExtra("game_source", gameSource)
    }

    override suspend fun scan(context: Context, androidDataAccessor: AndroidDataAccessor?): List<ScannedSteamGame> =
        GameNativeScanner.scan(context, androidDataAccessor)
}
