package com.nendo.argosy.hardware

import com.nendo.argosy.di.ApplicationContext
import com.nendo.argosy.domain.model.BatteryStep
import com.nendo.argosy.platform.PlatformContext
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

@Singleton
actual class BatteryMonitor @Inject actual constructor(@ApplicationContext context: PlatformContext) {
    private val _events = MutableSharedFlow<BatteryStep>()
    actual val events: SharedFlow<BatteryStep> = _events.asSharedFlow()

    actual fun start() = Unit

    actual fun stop() = Unit

    actual fun chargeTimeRemaining(): Duration? = null

    actual fun dischargeTimeRemaining(): Duration? = null
}
