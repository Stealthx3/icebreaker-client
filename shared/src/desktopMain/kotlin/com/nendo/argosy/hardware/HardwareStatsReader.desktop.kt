package com.nendo.argosy.hardware

import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
actual class HardwareStatsReader @Inject constructor() {
    private val sensors = LinuxHardwareSensors(File("/"))

    actual fun read(): HardwareSample = sensors.read()
}

/**
 * Live readings from the Linux kernel's sysfs under [root]: cpufreq for the CPU clock, amdgpu's
 * `gpu_busy_percent` and `pp_dpm_sclk` for the GPU, hwmon for temperatures and the fan, and
 * power_supply for the battery. A missing source reads as null.
 */
class LinuxHardwareSensors(private val root: File) {
    fun read(): HardwareSample {
        val cpus = dir("sys/devices/system/cpu").listFiles { f -> f.name.matches(CPU_DIR) }.orEmpty()
        val gpu = amdGpu()
        val hwmon = dir("sys/class/hwmon").listFiles().orEmpty().sortedBy { it.name }.mapNotNull { mon -> text(File(mon, "name"))?.let { it to mon } }
        val battery = dir("sys/class/power_supply").listFiles().orEmpty()
            .sortedBy { it.name }
            .firstOrNull { text(File(it, "type")) == "Battery" && text(File(it, "scope")) != "Device" }
        val fan = hwmon.firstNotNullOfOrNull { (_, mon) -> long(File(mon, "fan1_input"))?.let { mon to it } }
        return HardwareSample(
            cpuKhz = cpus.mapNotNull { long(File(it, "cpufreq/scaling_cur_freq")) }.maxOrNull()?.toInt(),
            cpuMaxKhz = cpus.mapNotNull { long(File(it, "cpufreq/cpuinfo_max_freq")) }.maxOrNull()?.toInt(),
            gpuHz = gpu?.let { clocks(it).firstOrNull { c -> c.second }?.first },
            gpuMaxHz = gpu?.let { clocks(it).maxOfOrNull { c -> c.first } },
            gpuBusyPercent = gpu?.let { long(File(it, "gpu_busy_percent"))?.toInt() },
            cpuTempC = hwmon.firstOrNull { it.first in CPU_SENSORS }?.let { celsius(File(it.second, "temp1_input")) },
            gpuTempC = hwmon.firstOrNull { it.first == "amdgpu" }?.let { celsius(File(it.second, "temp1_input")) },
            fanRpm = fan?.second?.toInt(),
            fanFraction = fan?.first?.let { long(File(it, "pwm1")) }?.let { (it / 255f).coerceIn(0f, 1f) },
            batteryTempC = battery?.let { long(File(it, "temp")) }?.let { it / 10f },
            batteryLevel = battery?.let { long(File(it, "capacity"))?.toInt() }
        )
    }

    private fun amdGpu(): File? = dir("sys/class/drm").listFiles { f -> f.name.matches(CARD_DIR) }.orEmpty()
        .sortedBy { it.name }
        .map { File(it, "device") }
        .firstOrNull { File(it, "gpu_busy_percent").isFile }

    private fun clocks(device: File): List<Pair<Long, Boolean>> =
        text(File(device, "pp_dpm_sclk"))?.lines().orEmpty().mapNotNull { line ->
            CLOCK_LINE.find(line)?.let { m -> m.groupValues[1].toLong() * 1_000_000L to line.trimEnd().endsWith("*") }
        }

    private fun celsius(file: File): Float? = long(file)?.let { it / 1000f }

    private fun dir(path: String) = File(root, path)

    private fun text(file: File): String? = runCatching { file.readText().trim() }.getOrNull()

    private fun long(file: File): Long? = text(file)?.toLongOrNull()

    private companion object {
        val CPU_DIR = Regex("cpu[0-9]+")
        val CARD_DIR = Regex("card[0-9]+")
        val CLOCK_LINE = Regex("""^\s*\d+:\s*(\d+)\s*[Mm][Hh]z""")
        val CPU_SENSORS = setOf("k10temp", "coretemp", "zenpower", "cpu_thermal")
    }
}
