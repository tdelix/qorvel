package io.github.zimbrel.qorvel.core.device

/** Video formats a hardware decoder of the device handles; 4K is [UHD]. */
enum class HardwareDecoding { HEVC, AV1, UHD, HDR }

/**
 * A reading of the device hardware, the measures the render level is chosen from, filled in `app-tv/device`.
 * Only [cpuMaxFrequencyKhz] can be missing (null): it comes from a `/sys` file some devices lack.
 *
 * @property totalMemoryBytes memory as `ActivityManager.MemoryInfo.totalMem` reports it, below the
 *   marketed capacity.
 * @property displayHdr whether the screen declares an HDR type (`Display.HdrCapabilities`); it
 *   informs, the render level does not read it.
 */
data class HardwareProfile(
    val totalMemoryBytes: Long,
    val isLowRamDevice: Boolean,
    val cpuCores: Int,
    val cpuMaxFrequencyKhz: Int?,
    val sdkInt: Int,
    val hardwareDecoders: Set<HardwareDecoding>,
    val displayHdr: Boolean,
)
