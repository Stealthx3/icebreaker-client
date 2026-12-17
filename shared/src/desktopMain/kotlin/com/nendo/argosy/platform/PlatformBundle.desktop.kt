package com.nendo.argosy.platform

import com.nendo.argosy.data.apps.HostAppLaunch

actual class PlatformBundle {
    private val values = mutableMapOf<String?, Any?>()

    actual fun putString(key: String?, value: String?) {
        values[key] = value
    }

    actual fun getString(key: String?): String? = values[key] as? String

    actual fun putInt(key: String?, value: Int) {
        values[key] = value
    }

    actual fun getInt(key: String?): Int = values[key] as? Int ?: 0

    actual fun getLong(key: String?, defaultValue: Long): Long = values[key] as? Long ?: defaultValue

    actual fun containsKey(key: String?): Boolean = key in values
}

actual fun PlatformContext.startActivity(intent: PlatformIntentType) {
    if (HostAppLaunch.launch(intent) || HostAppLaunch.openStorePage(intent)) return
    val uri = intent.data?.toString() ?: return
    if (intent.action == PlatformIntent.ACTION_VIEW && (uri.startsWith("https://") || uri.startsWith("http://"))) {
        runCatching { HostShell.spawn(listOf("xdg-open", uri), null) }
    }
}

actual fun PlatformContext.startActivity(intent: PlatformIntentType, options: PlatformBundle?) = startActivity(intent)
