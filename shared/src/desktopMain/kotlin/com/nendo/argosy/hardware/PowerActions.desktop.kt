package com.nendo.argosy.hardware

import com.nendo.argosy.data.emulator.background.RunningGames
import com.nendo.argosy.data.emulator.background.RunningGamesSnapshot
import com.nendo.argosy.data.repository.GameRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

@Singleton
actual class PowerActions @Inject constructor(
    private val runningGames: RunningGames,
    private val gameRepository: GameRepository
) {
    actual val running: StateFlow<RunningGamesSnapshot> get() = runningGames.state

    actual suspend fun watchRunning() = runningGames.watch()

    actual suspend fun currentRoute(): PowerRoute = PowerRoute.NONE

    actual suspend fun gameTitle(gameId: Long): String? = gameRepository.getById(gameId)?.title

    actual suspend fun appLabel(packageName: String): String? = null

    actual fun sleep(route: PowerRoute): Deferred<Boolean> = CompletableDeferred(false)

    actual fun restart(): Deferred<Boolean> = CompletableDeferred(false)

    actual fun powerOff(): Deferred<Boolean> = CompletableDeferred(false)

    actual fun openSystemPowerMenu(): Deferred<Boolean> = CompletableDeferred(false)

    actual fun openAccessibilitySettings() = Unit
}
