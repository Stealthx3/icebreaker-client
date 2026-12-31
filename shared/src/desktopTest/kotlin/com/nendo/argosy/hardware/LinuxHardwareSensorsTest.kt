package com.nendo.argosy.hardware

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinuxHardwareSensorsTest {

    private val root: File = createTempDirectory("sysfs").toFile()

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun readsADeckLikeMachine() {
        put("sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq", "2800000")
        put("sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq", "3500000")
        put("sys/devices/system/cpu/cpu1/cpufreq/scaling_cur_freq", "3100000")
        put("sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq", "9999999")
        put("sys/class/drm/card0/device/gpu_busy_percent", "42")
        put("sys/class/drm/card0/device/pp_dpm_sclk", "0: 200Mhz\n1: 1100Mhz *\n2: 1600Mhz\n")
        put("sys/class/hwmon/hwmon0/name", "amdgpu")
        put("sys/class/hwmon/hwmon0/temp1_input", "61000")
        put("sys/class/hwmon/hwmon1/name", "k10temp")
        put("sys/class/hwmon/hwmon1/temp1_input", "72500")
        put("sys/class/hwmon/hwmon2/name", "steamdeck_hwmon")
        put("sys/class/hwmon/hwmon2/fan1_input", "3400")
        put("sys/class/power_supply/ACAD/type", "Mains")
        put("sys/class/power_supply/BAT1/type", "Battery")
        put("sys/class/power_supply/BAT1/capacity", "87")
        put("sys/class/power_supply/BAT1/temp", "312")

        val sample = LinuxHardwareSensors(root).read()

        assertEquals(3100000, sample.cpuKhz)
        assertEquals(3500000, sample.cpuMaxKhz)
        assertEquals(42, sample.gpuBusyPercent)
        assertEquals(1_100_000_000L, sample.gpuHz)
        assertEquals(1_600_000_000L, sample.gpuMaxHz)
        assertEquals(61f, sample.gpuTempC)
        assertEquals(72.5f, sample.cpuTempC)
        assertEquals(3400, sample.fanRpm)
        assertNull(sample.fanFraction)
        assertEquals(87, sample.batteryLevel)
        assertEquals(31.2f, sample.batteryTempC)
    }

    @Test
    fun aMouseBatteryIsNotTheSystemBattery() {
        put("sys/class/power_supply/hidpp_battery_0/type", "Battery")
        put("sys/class/power_supply/hidpp_battery_0/scope", "Device")
        put("sys/class/power_supply/hidpp_battery_0/capacity", "55")
        assertNull(LinuxHardwareSensors(root).read().batteryLevel)
    }

    @Test
    fun aDesktopWithoutTheseSourcesReadsAllNull() {
        val sample = LinuxHardwareSensors(root).read()
        assertNull(sample.cpuKhz)
        assertNull(sample.gpuBusyPercent)
        assertNull(sample.batteryLevel)
        assertNull(sample.fanRpm)
    }

    private fun put(path: String, value: String) {
        File(root, path).apply { parentFile.mkdirs() }.writeText(value)
    }
}
