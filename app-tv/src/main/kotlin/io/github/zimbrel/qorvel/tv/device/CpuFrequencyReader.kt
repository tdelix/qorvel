package io.github.zimbrel.qorvel.tv.device

import java.io.File
import java.io.IOException

/**
 * Reads `cpu<N>/cpufreq/cpuinfo_max_freq` (kHz) under [cpuDir], `/sys/devices/system/cpu` on a device.
 * The maximum over the cores: on big.LITTLE chips `cpu0` is often a small core. Some devices lack
 * these files or deny them (SELinux): the frequency is then unknown, never an error.
 */
class CpuFrequencyReader(private val cpuDir: File) {

    fun maxFrequencyKhz(): Int? {
        val cores = try {
            cpuDir.listFiles { file -> CORE_NAME.matches(file.name) }
        } catch (_: SecurityException) {
            null
        } ?: return null
        return cores.mapNotNull(::readCore).maxOrNull()
    }

    private fun readCore(core: File): Int? = try {
        File(core, MAX_FREQUENCY_FILE).readText().trim().toIntOrNull()
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private companion object {
        val CORE_NAME = Regex("cpu[0-9]+")
        const val MAX_FREQUENCY_FILE = "cpufreq/cpuinfo_max_freq"
    }
}
