package com.nendo.argosy.hardware.pad

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

actual object MutedPadDevices {
    actual val devices: StateFlow<Set<PadDeviceIdentity>> = MutableStateFlow(emptySet())

    actual fun isDriverMuted(device: PadDeviceIdentity, muted: Set<PadDeviceIdentity>): Boolean = false
}
