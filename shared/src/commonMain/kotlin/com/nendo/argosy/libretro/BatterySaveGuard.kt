package com.nendo.argosy.libretro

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
import com.nendo.argosy.hardware.BatteryMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Calls [onCritical] when the battery falls to 5, 3 and 1 percent while discharging, at most once
 * each per discharge, and never while charging. It reads the battery through its own receiver in
 * the process that owns the game. Calls run one at a time on [scope]; [onCritical] picks its own
 * dispatcher.
 */
class BatterySaveGuard(
    context: Context,
    private val scope: CoroutineScope,
    private val onCritical: suspend () -> Unit
) {
    private val monitor = BatteryMonitor(context.applicationContext)
    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = scope.launch(Dispatchers.Main.immediate) {
            monitor.events.collect { step ->
                if (step.events.any { it.isCritical }) onCritical()
            }
        }
        monitor.start()
    }

    fun stop() {
        job?.cancel()
        job = null
        monitor.stop()
    }
}
