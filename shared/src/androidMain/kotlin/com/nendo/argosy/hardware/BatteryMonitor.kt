package com.nendo.argosy.hardware

import android.content.BroadcastReceiver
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
import android.content.IntentFilter
import android.os.BatteryManager
import com.nendo.argosy.platform.PlatformBuild as Build
import android.os.PowerManager
import com.nendo.argosy.domain.model.BatteryEvent
import com.nendo.argosy.domain.model.BatterySample
import com.nendo.argosy.domain.model.BatteryStep
import com.nendo.argosy.domain.model.advanceBattery
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

private const val EVENT_BUFFER = 8

/**
 * The battery as the process that started it sees it, read from the battery broadcast.
 * [events] emits each reading that set off at least one [BatteryEvent], with those events in
 * threshold order. The injected instance belongs to the main process; a game slot process builds
 * its own.
 */
@Singleton
actual class BatteryMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val _sample = MutableStateFlow<BatterySample?>(null)
    val sample: StateFlow<BatterySample?> = _sample.asStateFlow()

    private val _events = MutableSharedFlow<BatteryStep>(
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    actual val events: SharedFlow<BatteryStep> = _events.asSharedFlow()

    private var step: BatteryStep? = null
    private var receiver: BroadcastReceiver? = null

    actual fun start() {
        if (receiver != null) return
        val batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                onBatteryChanged(intent)
            }
        }
        receiver = batteryReceiver
        context.registerReceiver(batteryReceiver, IntentFilter(PlatformIntent.ACTION_BATTERY_CHANGED))
    }

    actual fun stop() {
        receiver?.let { registered -> runCatching { context.unregisterReceiver(registered) } }
        receiver = null
        step = null
    }

    actual fun chargeTimeRemaining(): Duration? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val batteryManager = context.getSystemService(BatteryManager::class.java) ?: return null
        val remainingMs = batteryManager.computeChargeTimeRemaining()
        return if (remainingMs > 0) Duration.ofMillis(remainingMs) else null
    }

    actual fun dischargeTimeRemaining(): Duration? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val powerManager = context.getSystemService(PowerManager::class.java) ?: return null
        return runCatching { powerManager.batteryDischargePrediction }.getOrNull()
            ?.takeIf { !it.isNegative && !it.isZero }
    }

    private fun onBatteryChanged(intent: Intent) {
        val current = intent.toBatterySample() ?: return
        val next = advanceBattery(step, current)
        step = next
        _sample.value = current
        if (next.events.isNotEmpty()) _events.tryEmit(next)
    }
}

/**
 * Reads a battery broadcast. Null when it reports no usable level. Charging means a charger is
 * attached or the battery reports charging or full.
 */
fun Intent.toBatterySample(): BatterySample? {
    val level = getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null
    val status = getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val plugged = getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    return BatterySample(
        level = level * 100 / scale,
        charging = plugged != 0 ||
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    )
}
