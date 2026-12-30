package io.github.zimbrel.qorvel.benchmark

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.traceprocessor.TraceProcessor
import java.io.Closeable
import kotlin.concurrent.thread

/**
 * The figures a test took by itself during an iteration (a time, a heap), handed to Macrobenchmark as one more metric once the
 * traces are read: the iterations come in the order they ran. The unit of a figure ends its name: `Ms`, `Mb`.
 */
@OptIn(ExperimentalMetricApi::class)
internal class Taken : TraceMetric() {
    private val iterations = mutableListOf<Map<String, Double>>()
    private var read = 0

    fun record(vararg figures: Pair<String, Double>) {
        iterations += figures.toMap()
    }

    override fun getMeasurements(captureInfo: CaptureInfo, traceSession: TraceProcessor.Session): List<Measurement> =
        checkNotNull(iterations.getOrNull(read++)) { "No figure taken for iteration $read" }.map { (name, value) -> Measurement(name, value) }
}

/**
 * The Java heap of the app in use, read from `dumpsys meminfo` every [PERIOD_MS]: the allocated part of its Dalvik heap, what the
 * app holds, garbage not yet collected included. A peak between two readings is not seen.
 */
internal class HeapSampler(private val packageName: String, private val shell: (String) -> String) : Closeable {
    @Volatile
    private var lastKb = 0L

    @Volatile
    private var peakKb = 0L

    @Volatile
    private var running = true

    private val reader = thread(isDaemon = true, name = "heap-sampler") {
        while (running) {
            runCatching { heapKb() }.getOrNull()?.let {
                lastKb = it
                peakKb = maxOf(peakKb, it)
            }
            Thread.sleep(PERIOD_MS)
        }
    }

    /** Starts a new peak from what is held now, which it returns, in MB. */
    fun mark(): Double {
        peakKb = lastKb
        return lastKb / KB_PER_MB
    }

    /** The most held since [mark], in MB. */
    fun peak(): Double = maxOf(peakKb, lastKb) / KB_PER_MB

    override fun close() {
        running = false
        reader.join()
    }

    private fun heapKb(): Long? {
        val text = shell("dumpsys meminfo $packageName")
        // Pss, private dirty and clean, swapped, then the heap's size, allocated and free parts: the allocated one is the one before the last.
        val row = text.lineSequence().firstOrNull { it.trimStart().startsWith(DALVIK_HEAP) } ?: return null
        val numbers = NUMBER.findAll(row.substringAfter(DALVIK_HEAP)).map { it.value.toLong() }.toList()
        return numbers.getOrNull(numbers.size - 2)
    }

    private companion object {
        const val PERIOD_MS = 500L
        const val KB_PER_MB = 1024.0
        const val DALVIK_HEAP = "Dalvik Heap"
        val NUMBER = Regex("\\d+")
    }
}
