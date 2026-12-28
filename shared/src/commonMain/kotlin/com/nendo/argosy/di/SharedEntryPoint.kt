package com.nendo.argosy.di

import com.nendo.argosy.platform.PlatformContext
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
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.ui.common.CoverGlowSourceEntryPoint
import com.nendo.argosy.ui.common.achievements.AchievementCommentsEntryPoint
import com.nendo.argosy.ui.components.keyboard.ControllerKeyboardEntryPoint
import com.nendo.argosy.ui.components.nowplaying.NowPlayingPillEntryPoint
import com.nendo.argosy.ui.components.update.UpdatePromptEntryPoint

/**
 * The singletons composables reach without a view model, gathered from each surface's own
 * interface so Android exposes them through one Hilt entry point and the desktop through its
 * component.
 */
interface SharedEntryPoint :
    CoverGlowSourceEntryPoint,
    AchievementCommentsEntryPoint,
    ControllerKeyboardEntryPoint,
    NowPlayingPillEntryPoint,
    UpdatePromptEntryPoint

expect fun sharedEntryPoint(context: PlatformContext): SharedEntryPoint
