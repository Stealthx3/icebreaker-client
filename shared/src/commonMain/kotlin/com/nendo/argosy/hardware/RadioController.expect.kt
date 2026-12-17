package com.nendo.argosy.hardware


expect class RadioController {
    val wifi: WifiNetworks

    val canToggle: Boolean

    fun status(): RadioStatus

    fun setWifiEnabled(enabled: Boolean): Boolean

    fun setBluetoothEnabled(enabled: Boolean): Boolean

    fun hasBluetoothPermission(): Boolean

    fun pairedDevices(): List<PairedBluetoothDevice>

    val bluetooth: BluetoothPairing

    fun hasWifiPermission(): Boolean

    fun publicWifiConnection(): WifiConnection?

    fun publicWifiScanResults(): List<WifiScanResult>

    fun startPublicWifiScan(): Boolean

    fun wifiPermissions(): List<String>
}
