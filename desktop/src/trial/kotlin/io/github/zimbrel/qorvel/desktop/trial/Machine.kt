package io.github.zimbrel.qorvel.desktop.trial

import java.awt.GraphicsEnvironment
import java.awt.HeadlessException
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path

/** What the trial says of the computer and what it measures on it, read from the system and nowhere else. */
object Machine {
    /** One line each: nothing that names the user, the computer or a folder. */
    fun description(): List<String> = listOf(
        "Distribution : ${osName()}",
        "Noyau : ${read("/proc/sys/kernel/osrelease")?.trim() ?: UNKNOWN}",
        "Session : ${System.getenv("XDG_SESSION_TYPE") ?: UNKNOWN}, bureau ${System.getenv("XDG_CURRENT_DESKTOP") ?: UNKNOWN}",
        "Processeur : ${value("/proc/cpuinfo", "model name") ?: UNKNOWN}, ${Runtime.getRuntime().availableProcessors()} fils",
        "Mémoire : ${kilobytes("/proc/meminfo", "MemTotal")?.let { "${it / 1024} Mo" } ?: UNKNOWN}",
        "Pilote graphique : ${graphicsDrivers().ifEmpty { listOf(UNKNOWN) }.joinToString()}",
        "Écran : ${screens()}",
        "Java : ${System.getProperty("java.version")} (${System.getProperty("java.vendor")})",
    )

    private fun osName() = value("/etc/os-release", "PRETTY_NAME", '=')?.trim('"') ?: UNKNOWN

    private fun graphicsDrivers(): List<String> = (0..3).mapNotNull { value("/sys/class/drm/card$it/device/uevent", "DRIVER", '=') }

    private fun screens(): String = try {
        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.joinToString { screen ->
            val mode = screen.displayMode
            "${mode.width} × ${mode.height} à ${mode.refreshRate} Hz, échelle ${screen.defaultConfiguration.defaultTransform.scaleX}"
        }
    } catch (_: HeadlessException) {
        UNKNOWN
    }

    private val system = ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean

    /** What the processors did so far: this program alone, and all of them together, in nanoseconds of one processor. */
    class Work(val at: Long, val own: Long, val all: Long?)

    fun work() = Work(System.nanoTime(), system?.processCpuTime ?: 0, allWork())

    /** The time not idle, in hundredths of a second whatever the kernel: the unit of `/proc/stat` on every distribution. */
    private fun allWork(): Long? {
        val times = read("/proc/stat")?.lineSequence()?.first()?.split(' ')?.mapNotNull(String::toLongOrNull) ?: return null
        // User, nice, system, idle, waiting for a disk, then the interruptions; the guests are counted in the first.
        return times.filterIndexed { index, _ -> index in 0..2 || index in 5..7 }.sum() * 10_000_000
    }

    /** The memory held now, and the most it ever was, in megabytes. */
    fun memory(): Long? = kilobytes("/proc/self/status", "VmRSS")?.div(1024)

    fun mostMemory(): Long? = kilobytes("/proc/self/status", "VmHWM")?.div(1024)

    private fun kilobytes(file: String, key: String): Long? = value(file, key)?.removeSuffix("kB")?.trim()?.toLongOrNull()

    private fun value(file: String, key: String, separator: Char = ':'): String? =
        read(file)?.lineSequence()?.firstOrNull { it.substringBefore(separator).trim() == key }?.substringAfter(separator)?.trim()

    private fun read(file: String): String? = runCatching { Files.readString(Path.of(file)) }.getOrNull()

    private const val UNKNOWN = "inconnu"
}
