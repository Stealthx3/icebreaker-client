package com.nendo.argosy.hardware

import com.nendo.argosy.domain.model.BatteryStep
import com.nendo.argosy.platform.PlatformContext
import java.time.Duration
import kotlinx.coroutines.flow.SharedFlow

expect class BatteryMonitor(context: PlatformContext) {
    val events: SharedFlow<BatteryStep>

    fun start()

    fun stop()

    fun chargeTimeRemaining(): Duration?

    fun dischargeTimeRemaining(): Duration?
}
