package com.nendo.argosy.hardware

import com.nendo.argosy.data.emulator.background.RunningGamesSnapshot
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

expect class PowerActions {
    val running: StateFlow<RunningGamesSnapshot>

    suspend fun watchRunning()

    suspend fun currentRoute(): PowerRoute

    suspend fun gameTitle(gameId: Long): String?

    suspend fun appLabel(packageName: String): String?

    fun sleep(route: PowerRoute): Deferred<Boolean>

    fun restart(): Deferred<Boolean>

    fun powerOff(): Deferred<Boolean>

    fun openSystemPowerMenu(): Deferred<Boolean>

    fun openAccessibilitySettings()
}
