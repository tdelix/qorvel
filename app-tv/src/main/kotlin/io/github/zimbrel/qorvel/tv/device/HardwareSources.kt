package io.github.zimbrel.qorvel.tv.device

import io.github.zimbrel.qorvel.core.device.HardwareDecoding

/**
 * Where the hardware measures behind the render level come from. Blocking calls, made off the main
 * thread by [HardwareProbe]. Only [cpuMaxFrequencyKhz] may be unknown; any other failure is thrown.
 */
interface HardwareSources {
    fun totalMemoryBytes(): Long
    fun isLowRamDevice(): Boolean
    fun cpuCores(): Int

    /** The fastest core's maximum frequency, or null when the device does not expose it. */
    fun cpuMaxFrequencyKhz(): Int?
    fun sdkInt(): Int
    fun hardwareDecoders(): Set<HardwareDecoding>

    /** Whether the screen declares an HDR type; false without a screen. */
    fun displayHdr(): Boolean
}
