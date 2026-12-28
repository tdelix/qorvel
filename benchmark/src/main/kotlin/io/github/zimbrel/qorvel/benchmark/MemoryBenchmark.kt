package io.github.zimbrel.qorvel.benchmark

import android.os.SystemClock
import android.util.Log
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.teststreams.TestStreams
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The memory the app holds while it plays: read every ten seconds of some minutes of one channel, after twenty zaps, on the stream of a
 * picture of 64 × 64. What a large picture takes, in what is loaded ahead of it and in the decoder, is not in it. Each reading is in the
 * log of the bench, for a slope to be seen. Budgets: benchmark/budgets.tsv.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class MemoryBenchmark {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source = LocalSource()

    @After
    fun stopServing() = source.close()

    @Test
    fun pssAfterFiveMinutesAndTwentyZaps() = measure(READINGS) { watchFirstChannel(source) }

    /** Both channels read by libVLC, as their menu has it. A minute: the slope over twenty changes has its own test on the emulator. */
    @Test
    fun pssWithLibVlcAfterTwentyZaps() = measure(LIBVLC_READINGS) {
        watchFirstChannel(source) {
            readWithLibVlc(it)
            device.pressDPadDown()
            readWithLibVlc(LocalSource.ZAP_CHANNELS.keys.last())
            device.pressDPadUp()
        }
    }

    private fun measure(readings: Int, watch: MacrobenchmarkScope.() -> Unit) {
        val taken = Taken()
        val held = mutableListOf<Int>()
        benchmark.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(taken),
            // One: the readings are many, and an iteration takes minutes.
            iterations = 1,
            // Read before the trace starts: one of six minutes would fill the device.
            setupBlock = {
                watch()
                repeat(ZAPS) { zap() }
                // Every zap was one, and the last is back on the first channel.
                assertEquals("times the second channel was opened", ZAPS / 2, source.timesOpened(TestStreams.longTs))
                assertEquals("times the first channel was opened", 1 + ZAPS / 2, source.timesOpened(TestStreams.longHls))
                val start = SystemClock.elapsedRealtime()
                repeat(readings) { reading ->
                    // From the start, whatever a reading takes: the stream ends half a minute after the last one.
                    Thread.sleep((start + reading * EVERY_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                    held += pssMb(device.executeShellCommand("dumpsys meminfo $PACKAGE"), PACKAGE)
                    Log.i(TAG, "PSS after ${reading * EVERY_MS / 1_000} s: ${held.last()} MB")
                }
                assertEquals("the channel, opened again while it was watched", 1 + ZAPS / 2, source.timesOpened(TestStreams.longHls))
                assertEquals("streams open at once, as the provider sees them", 1, source.connections.most())
            },
        ) {
            taken.record("pssMaxMb" to held.max().toDouble(), "pssLastMb" to held.last().toDouble())
        }
    }

    private companion object {
        const val TAG = "MemoryBench"
        const val EVERY_MS = 10_000L

        /** From the start to the end of five minutes, both included. */
        const val READINGS = 31
        const val LIBVLC_READINGS = 7
    }
}
