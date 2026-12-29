package io.github.zimbrel.qorvel.tv.device

import io.github.zimbrel.qorvel.core.device.HardwareProfile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Reads the device hardware into the [HardwareProfile] of `core` (measured here, the level is chosen
 * in `core`). Every source is read on [ioDispatcher]; a failing source fails the reading, no value is made up.
 */
class HardwareProbe(
    private val sources: HardwareSources,
    private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun measure(): HardwareProfile = withContext(ioDispatcher) {
        HardwareProfile(
            totalMemoryBytes = sources.totalMemoryBytes(),
            isLowRamDevice = sources.isLowRamDevice(),
            cpuCores = sources.cpuCores(),
            cpuMaxFrequencyKhz = sources.cpuMaxFrequencyKhz(),
            sdkInt = sources.sdkInt(),
            hardwareDecoders = sources.hardwareDecoders(),
            displayHdr = sources.displayHdr(),
        )
    }
}
