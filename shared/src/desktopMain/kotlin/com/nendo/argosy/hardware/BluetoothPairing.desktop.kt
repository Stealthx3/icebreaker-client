package com.nendo.argosy.hardware

actual class BluetoothPairing {
    actual interface Listener {
        actual fun onFound(device: NearbyBluetoothDevice)
        actual fun onDiscoveryFinished()
        actual fun onBondChanged(address: String, bonded: Boolean, failed: Boolean)
    }

    actual val canForget: Boolean = false

    actual fun missingPermissions(): List<String> = emptyList()

    actual fun watch(listener: Listener): AutoCloseable = AutoCloseable {}

    actual fun startDiscovery(): Boolean = false

    actual fun cancelDiscovery() = Unit

    actual fun pair(address: String): Boolean = false

    actual fun forget(address: String): Boolean = false

    actual companion object {
        actual fun requiredPermissions(): List<String> = emptyList()
    }
}
