package com.nendo.argosy.core.input

import com.nendo.argosy.platform.PlatformInputDevice as InputDevice
import com.nendo.argosy.platform.PlatformInputDevices
import com.nendo.argosy.platform.PlatformInputEvent as InputEvent
import com.nendo.argosy.util.SafeCoroutineScope
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val CONTROLLER_EVENT_BUFFER = 16
private const val CONNECT_SETTLE_MS = 1_500L

@Singleton
actual class ConnectedControllerTracker @Inject constructor() {
    private val scope = SafeCoroutineScope(Dispatchers.IO, "ConnectedControllerTracker")
    private val refreshLane = Dispatchers.IO.limitedParallelism(1)
    private val activeState = ActiveControllerState()
    private val deviceGeneration = MutableStateFlow(0)
    private val presence = ControllerPresence()
    private val settler = ControllerEventSettler(CONNECT_SETTLE_MS)
    @Volatile private var settleJob: Job? = null
    private val seenDeviceIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    private val _controllers = MutableStateFlow(readControllers().also { synchronized(presence) { presence.update(it) } })
    actual val controllers: StateFlow<List<ConnectedPad>> = _controllers.asStateFlow()

    private val _connectedControllerIds = MutableStateFlow(idsOf(_controllers.value))
    actual val connectedControllerIds: StateFlow<Set<String>> = _connectedControllerIds.asStateFlow()

    private val _controllerEvents = MutableSharedFlow<ControllerEvent>(
        extraBufferCapacity = CONTROLLER_EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    actual val controllerEvents: SharedFlow<ControllerEvent> = _controllerEvents.asSharedFlow()

    actual val activeController: StateFlow<ActiveController?> = activeState.active

    actual val activePad: StateFlow<ActivePad> =
        combine(activeController, deviceGeneration) { active, _ -> activePadOf(active) }
            .flowOn(Dispatchers.IO)
            .stateIn(scope, SharingStarted.Eagerly, activePadOf(null))

    actual fun wasRemoved(deviceId: Int): Boolean =
        deviceId in seenDeviceIds && PlatformInputDevices.getDevice(deviceId) == null

    actual fun noteInput(event: InputEvent) = activeState.noteInput(event)

    actual fun holdActiveController(held: Boolean) = activeState.setHeld(held)

    actual fun activeDevice(): InputDevice? = deviceOf(activeController.value)

    actual fun detectActive(): DetectionResult = detectActive(activeController.value)

    actual fun refresh(): Job = scope.launch(refreshLane) { refreshNow() }

    private fun refreshNow() {
        val snapshot = readControllers()
        val events = synchronized(presence) {
            settler.offer(presence.update(snapshot), System.currentTimeMillis())
        }
        _controllers.value = snapshot
        _connectedControllerIds.value = idsOf(snapshot)
        events.forEach { _controllerEvents.tryEmit(it) }
        scheduleSettledConnects()
        activeState.onPadsChanged(devices().filter { it.actsAsGamepad() }.map { it.toActiveController() })
        deviceGeneration.value++
    }

    private fun scheduleSettledConnects() {
        val wait = synchronized(presence) { settler.nextDueIn(System.currentTimeMillis()) } ?: return
        settleJob?.cancel()
        settleJob = scope.launch {
            delay(wait)
            val settled = synchronized(presence) { settler.due(System.currentTimeMillis()) }
            settled.forEach { _controllerEvents.tryEmit(it) }
            scheduleSettledConnects()
        }
    }

    private fun deviceOf(active: ActiveController?): InputDevice? =
        active?.let { PlatformInputDevices.getDevice(it.deviceId) }?.takeIf { it.actsAsGamepad() }

    private fun detectActive(active: ActiveController?): DetectionResult =
        ControllerDetector.detectFor(deviceOf(active))

    private fun activePadOf(active: ActiveController?): ActivePad =
        ActivePad(controllerId = active?.controllerId, layout = detectActive(active).layout)

    private fun devices(): List<InputDevice> =
        PlatformInputDevices.getDeviceIds().toList()
            .onEach { seenDeviceIds.add(it) }
            .mapNotNull { PlatformInputDevices.getDevice(it) }

    private fun readControllers(): List<ConnectedPad> =
        devices().filter { it.isPhysicalGamepad() }.map { it.toConnectedPad() }.distinctBy { it.controllerId }

    private fun idsOf(controllers: List<ConnectedPad>): Set<String> =
        controllers.mapTo(mutableSetOf()) { it.controllerId }
}
