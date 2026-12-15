package com.nendo.argosy.hardware

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
actual class RadioController @Inject constructor() {
    private val radios = LinuxRadios(java.io.File("/"))

    actual val wifi: WifiNetworks = WifiNetworks { null }

    actual val canToggle: Boolean get() = false

    actual fun status(): RadioStatus = radios.status()

    actual fun setWifiEnabled(enabled: Boolean): Boolean = false

    actual fun setBluetoothEnabled(enabled: Boolean): Boolean = false

    actual fun hasBluetoothPermission(): Boolean = false

    actual fun pairedDevices(): List<PairedBluetoothDevice> = emptyList()

    actual val bluetooth: BluetoothPairing = BluetoothPairing()

    actual fun hasWifiPermission(): Boolean = false

    actual fun publicWifiConnection(): WifiConnection? = null

    actual fun publicWifiScanResults(): List<WifiScanResult> = emptyList()

    actual fun startPublicWifiScan(): Boolean = false

    actual fun wifiPermissions(): List<String> = emptyList()
}

/**
 * Wi-Fi and Bluetooth status read from sysfs under [root], with no D-Bus: rfkill for whether each
 * radio is on, and a wireless interface whose operstate is `up` for a Wi-Fi connection.
 */
class LinuxRadios(private val root: java.io.File) {
    fun status(): RadioStatus {
        val switches = java.io.File(root, "sys/class/rfkill").listFiles().orEmpty().mapNotNull { dir ->
            val type = read(dir, "type") ?: return@mapNotNull null
            type to (read(dir, "soft") == "0" && read(dir, "hard") == "0")
        }
        val wireless = java.io.File(root, "sys/class/net").listFiles().orEmpty()
            .filter { java.io.File(it, "wireless").isDirectory || java.io.File(it, "phy80211").exists() }
        val wifiSwitches = switches.filter { it.first == "wlan" }
        val wifiEnabled = if (wifiSwitches.isEmpty()) wireless.isNotEmpty() else wifiSwitches.any { it.second }
        val bluetoothPresent = java.io.File(root, "sys/class/bluetooth").listFiles().orEmpty().any { it.name.startsWith("hci") }
        return RadioStatus(
            wifiEnabled = wifiEnabled,
            wifiConnected = wifiEnabled && wireless.any { read(it, "operstate") == "up" },
            bluetoothEnabled = bluetoothPresent && switches.any { it.first == "bluetooth" && it.second }
        )
    }

    private fun read(dir: java.io.File, name: String): String? =
        runCatching { java.io.File(dir, name).readText().trim() }.getOrNull()
}
