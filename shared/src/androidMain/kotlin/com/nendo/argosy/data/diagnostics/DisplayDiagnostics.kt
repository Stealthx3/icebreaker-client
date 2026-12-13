package com.nendo.argosy.data.diagnostics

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
import com.nendo.argosy.platform.DISPLAY_SERVICE
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import com.nendo.argosy.data.model.DisplayKind
import com.nendo.argosy.data.model.DisplaySnapshot
import com.nendo.argosy.util.ScreenCatalog
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Every display the system reports, with its panel size from the active display mode. Roles are
 * not read here; the caller attaches them from the dual-screen manager.
 */
@Singleton
actual class DisplayDiagnostics @Inject constructor(
    @ApplicationContext private val context: Context,
    private val screenCatalog: ScreenCatalog
) {
    private val displayManager = context.getSystemService(DISPLAY_SERVICE) as DisplayManager

    actual suspend fun read(): List<DisplaySnapshot> = withContext(Dispatchers.IO) {
        val screens = screenCatalog.attachedScreens().associateBy { it.displayId }
        displayManager.displays
            .sortedBy { it.displayId }
            .map { display ->
                val screen = screens[display.displayId]
                val kind = when {
                    screen == null -> DisplayKind.VIRTUAL
                    screen.builtIn -> DisplayKind.BUILT_IN
                    else -> DisplayKind.EXTERNAL
                }
                snapshotOf(display, screen?.key, kind)
            }
    }

    private fun snapshotOf(display: Display, physicalId: String?, kind: DisplayKind): DisplaySnapshot {
        val mode = display.mode
        val density = runCatching {
            context.createDisplayContext(display).resources.displayMetrics.densityDpi
        }.getOrNull() ?: DisplayMetrics.DENSITY_DEFAULT
        return DisplaySnapshot(
            displayId = display.displayId,
            physicalId = physicalId,
            name = display.name.orEmpty(),
            widthPx = mode.physicalWidth,
            heightPx = mode.physicalHeight,
            widthDp = toDp(mode.physicalWidth, density),
            heightDp = toDp(mode.physicalHeight, density),
            densityDpi = density,
            refreshRateHz = display.refreshRate,
            kind = kind
        )
    }

    private fun toDp(px: Int, densityDpi: Int): Int =
        if (densityDpi <= 0) px else px * DisplayMetrics.DENSITY_DEFAULT / densityDpi
}
