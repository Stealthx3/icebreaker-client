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
import com.nendo.argosy.data.preferences.SessionStateStore
import com.nendo.argosy.data.preferences.UserPreferencesRepository

/**
 * Turns dual-screen mode on or off everywhere it is read: the stored preference, the live display
 * helper and the session store the companion checks at start. Turning it on also clears the
 * single-screen fallback latch.
 */
suspend fun applyDualScreenEnabled(
    context: Context,
    preferencesRepository: UserPreferencesRepository,
    displayAffinityHelper: DisplayAffinityHelper,
    enabled: Boolean
) {
    preferencesRepository.setDualScreenEnabled(enabled)
    displayAffinityHelper.dualScreenEnabled = enabled
    val sessionStore = SessionStateStore(context)
    sessionStore.setDualScreenEnabled(enabled)
    if (enabled) {
        sessionStore.setSecondaryDisplayUsable(true)
        displayAffinityHelper.secondaryDisplayUsable = true
    }
}
