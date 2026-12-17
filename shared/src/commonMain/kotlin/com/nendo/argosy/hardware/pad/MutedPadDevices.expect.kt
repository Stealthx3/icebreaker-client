package com.nendo.argosy.hardware.pad

import kotlinx.coroutines.flow.StateFlow

expect object MutedPadDevices {
    val devices: StateFlow<Set<PadDeviceIdentity>>

    fun isDriverMuted(device: PadDeviceIdentity, muted: Set<PadDeviceIdentity>): Boolean
}
