package com.nendo.argosy.hardware

expect class BluetoothPairing {
    interface Listener {
        fun onFound(device: NearbyBluetoothDevice)
        fun onDiscoveryFinished()
        fun onBondChanged(address: String, bonded: Boolean, failed: Boolean)
    }

    val canForget: Boolean

    fun missingPermissions(): List<String>

    fun watch(listener: Listener): AutoCloseable

    fun startDiscovery(): Boolean

    fun cancelDiscovery()

    fun pair(address: String): Boolean

    fun forget(address: String): Boolean

    companion object {
        fun requiredPermissions(): List<String>
    }
}
