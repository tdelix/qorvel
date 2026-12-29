package io.github.zimbrel.qorvel.core.device

import kotlin.math.roundToLong

/**
 * The diagnostic line of a hardware reading and the level it gave, read on a device to recalibrate
 * the thresholds. Hardware figures only: no device, account or source identifier ever enters it.
 */
object HardwareDiagnostic {
    private const val UNKNOWN = "unknown"
    private const val NONE = "none"
    private const val PERMILLE = 1000.0

    /**
     * @param heapBytes the most the app may take for its objects, as Android says.
     * @param streamBytes what the app lets the player keep of a stream there, at [level].
     */
    fun line(profile: HardwareProfile, level: RenderLevel, slowFrameShare: Double?, heapBytes: Long, streamBytes: Long): String = listOf(
        "memoryBytes" to profile.totalMemoryBytes,
        "lowRam" to profile.isLowRamDevice,
        "cores" to profile.cpuCores,
        "cpuMaxKhz" to (profile.cpuMaxFrequencyKhz ?: UNKNOWN),
        "api" to profile.sdkInt,
        "decoders" to profile.hardwareDecoders.map { it.name }.sorted().joinToString(",").ifEmpty { NONE },
        "displayHdr" to profile.displayHdr,
        "level" to level.code,
        "slowFrames" to (slowFrameShare?.let(::threeDecimals) ?: NONE),
        "heapBytes" to heapBytes,
        "streamBytes" to streamBytes,
    ).joinToString(" ") { (name, value) -> "$name=$value" }

    // commonMain has no String.format: the share (0 to 1) is written by hand, rounded half up.
    private fun threeDecimals(share: Double): String {
        val permille = (share * PERMILLE).roundToLong()
        return "${permille / 1000}.${(permille % 1000).toString().padStart(3, '0')}"
    }
}
