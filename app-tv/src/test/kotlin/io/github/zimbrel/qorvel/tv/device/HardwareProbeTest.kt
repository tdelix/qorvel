package io.github.zimbrel.qorvel.tv.device

import io.github.zimbrel.qorvel.core.device.HardwareDecoding
import io.github.zimbrel.qorvel.core.device.HardwareProfile
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors

class HardwareProbeTest {

    private var probeThread: Thread? = null
    private val executor = Executors.newSingleThreadExecutor { task -> Thread(task).also { probeThread = it } }
    private val dispatcher = executor.asCoroutineDispatcher()

    @After
    fun tearDown() = executor.shutdown()

    private class FakeSources(
        private val frequency: Int? = 2_016_000,
        private val memoryFailure: Exception? = null,
    ) : HardwareSources {
        val threads = mutableSetOf<Thread>()

        private fun <T> read(value: T): T = value.also { threads += Thread.currentThread() }

        override fun totalMemoryBytes(): Long {
            memoryFailure?.let { throw it }
            return read(2_000_000_000L)
        }
        override fun isLowRamDevice(): Boolean = read(false)
        override fun cpuCores(): Int = read(4)
        override fun cpuMaxFrequencyKhz(): Int? = read(frequency)
        override fun sdkInt(): Int = read(28)
        override fun hardwareDecoders(): Set<HardwareDecoding> = read(setOf(HardwareDecoding.HEVC, HardwareDecoding.UHD))
        override fun displayHdr(): Boolean = read(true)
    }

    @Test
    fun theProfileCarriesEveryMeasureOfTheSources() = runBlocking {
        val profile = HardwareProbe(FakeSources(), dispatcher).measure()

        assertEquals(
            HardwareProfile(
                totalMemoryBytes = 2_000_000_000L,
                isLowRamDevice = false,
                cpuCores = 4,
                cpuMaxFrequencyKhz = 2_016_000,
                sdkInt = 28,
                hardwareDecoders = setOf(HardwareDecoding.HEVC, HardwareDecoding.UHD),
                displayHdr = true,
            ),
            profile,
        )
    }

    @Test
    fun aMissingFrequencyIsUnknownAndTheOtherMeasuresStay() = runBlocking {
        val profile = HardwareProbe(FakeSources(frequency = null), dispatcher).measure()

        assertNull(profile.cpuMaxFrequencyKhz)
        assertEquals(2_000_000_000L, profile.totalMemoryBytes)
        assertEquals(4, profile.cpuCores)
        assertEquals(28, profile.sdkInt)
    }

    @Test
    fun aFailingSourceFailsTheReadingInsteadOfInventingAValue() {
        val failure = IllegalStateException("memory source broken")
        val thrown = runCatching {
            runBlocking { HardwareProbe(FakeSources(memoryFailure = failure), dispatcher).measure() }
        }.exceptionOrNull()

        // Coroutines debug mode may rethrow a copy carrying the caller's stack: same type and message.
        assertEquals(failure::class, thrown!!::class)
        assertEquals(failure.message, thrown.message)
    }

    @Test
    fun theSourcesAreReadOnTheInjectedDispatcher() = runBlocking {
        val sources = FakeSources()
        HardwareProbe(sources, dispatcher).measure()

        assertTrue(sources.threads.isNotEmpty())
        assertEquals(setOf(probeThread), sources.threads)
    }
}
