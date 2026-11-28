package com.nendo.argosy.hardware

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LinuxRadiosTest {

    private val root: File = createTempDirectory("radios").toFile()

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun aConnectedLaptopWithBluetoothOn() {
        rfkill("rfkill0", "wlan", soft = 0)
        rfkill("rfkill1", "bluetooth", soft = 0)
        put("sys/class/net/wlan0/operstate", "up")
        File(root, "sys/class/net/wlan0/wireless").mkdirs()
        File(root, "sys/class/bluetooth/hci0").mkdirs()
        assertEquals(RadioStatus(wifiEnabled = true, wifiConnected = true, bluetoothEnabled = true), LinuxRadios(root).status())
    }

    @Test
    fun radiosSwitchedOffReadAsOff() {
        rfkill("rfkill0", "wlan", soft = 1)
        rfkill("rfkill1", "bluetooth", soft = 1)
        put("sys/class/net/wlan0/operstate", "down")
        File(root, "sys/class/net/wlan0/wireless").mkdirs()
        File(root, "sys/class/bluetooth/hci0").mkdirs()
        assertEquals(RadioStatus(), LinuxRadios(root).status())
    }

    @Test
    fun aWiredDesktopHasNoRadios() {
        put("sys/class/net/eth0/operstate", "up")
        assertEquals(RadioStatus(), LinuxRadios(root).status())
    }

    private fun rfkill(name: String, type: String, soft: Int) {
        put("sys/class/rfkill/$name/type", type)
        put("sys/class/rfkill/$name/soft", soft.toString())
        put("sys/class/rfkill/$name/hard", "0")
    }

    private fun put(path: String, value: String) {
        File(root, path).apply { parentFile.mkdirs() }.writeText(value)
    }
}
