package io.github.zimbrel.qorvel.benchmark

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.traceprocessor.TraceProcessor

/**
 * The time of a zap, from the moments the app marks in the system trace: from the channel asked for to the first picture of its stream,
 * and to the stream playing, which waits for enough of it to be loaded; then how many times it ran out of it. What the key takes to
 * reach the player is not in it. An iteration without one of the moments fails, rather than leave the slowest zap out.
 */
@OptIn(ExperimentalMetricApi::class)
internal class ZapMetric : TraceMetric() {

    override fun getMeasurements(captureInfo: CaptureInfo, traceSession: TraceProcessor.Session): List<Measurement> {
        val marks = traceSession.querySlices("Zap.%", packageName = captureInfo.targetPackageName).sortedBy { it.ts }
        val asked = checkNotNull(marks.lastOrNull { it.name == "Zap.asked" }) { "No channel asked for" }
        fun after(name: String) = marks.filter { it.name == name && it.ts > asked.ts }.map { (it.ts - asked.ts) / NS_PER_MS }
        val playing = after("Zap.playing")
        return listOf(
            Measurement("Zap.toFirstImageMs", checkNotNull(after("Zap.firstImage").firstOrNull()) { "No picture of the channel asked for" }),
            Measurement("Zap.toPlayingMs", checkNotNull(playing.firstOrNull()) { "The channel asked for did not play" }),
            Measurement("Zap.ranOutCount", playing.size - 1.0),
        )
    }

    private companion object {
        const val NS_PER_MS = 1_000_000.0
    }
}
