package io.github.zimbrel.qorvel.desktop.trial

import io.github.zimbrel.qorvel.desktop.picture.ComposePicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Plays each stream in turn with one engine, and writes what it measures of each. */
class Trial(private val engine: TrialEngine, private val picture: ComposePicture?, private val server: StreamServer, private val report: Report) {
    suspend fun measureAll(onStep: (String) -> Unit) {
        report.head()
        for ((name, video, url) in streams(server)) {
            onStep(name)
            val measure = measure(name, video, url)
            report.measure(measure)
            engine.failure?.let { report.line("   $name : $it") }
        }
    }

    /** For what the eye judges: plays until the engine is closed. */
    suspend fun playOn() {
        withContext(Dispatchers.IO) { engine.open(server.ts(H264_50)) }
    }

    private suspend fun measure(name: String, video: TrialVideo, url: String): Measure = withContext(Dispatchers.IO) {
        server.mostOpen()
        val painted = picture?.painted ?: 0
        val asked = System.nanoTime()
        engine.open(url)
        val firstMs = firstPicture(painted, asked)
        if (firstMs != null) delay(SETTLE_MS)
        val shownBefore = shown()
        val lostBefore = engine.lost
        val before = Machine.work()
        delay(if (firstMs != null) MEASURE_MS else 0)
        val after = Machine.work()
        val nanos = (after.at - before.at).coerceAtLeast(1)
        val result = Measure(
            stream = name,
            firstPictureMs = firstMs,
            processor = 100.0 * (after.own - before.own) / nanos,
            allProcessors = before.all?.let { all -> after.all?.let { 100.0 * (it - all) / nanos } },
            expected = Math.round(nanos / 1e9 * video.fps),
            shown = shownBefore?.let { from -> shown()?.minus(from) },
            lost = engine.lost?.minus(lostBefore ?: 0),
            memoryMb = Machine.memory(),
            decoding = if (firstMs == null) "-" else engine.decoding,
            connections = server.mostOpen(),
        )
        engine.stop()
        awaitClosed()
        result
    }

    /** What the window painted where Compose draws the picture, else what the engine says. */
    private fun shown(): Long? = picture?.painted ?: engine.shown

    private suspend fun firstPicture(painted: Long, asked: Long): Long? {
        while (engine.failure == null) {
            val ms = (System.nanoTime() - asked) / 1_000_000
            if (picture?.let { it.painted > painted } ?: engine.hasPicture) return ms
            if (ms > LONGEST_WAIT_MS) return null
            delay(STEP_MS)
        }
        return null
    }

    /** The next stream is asked for once nothing is open any more, and the last picture painted. */
    private suspend fun awaitClosed() {
        repeat((LONGEST_CLOSE_MS / STEP_MS).toInt()) {
            if (server.openNow == 0) return awaitStill { picture?.painted ?: 0 }
            delay(STEP_MS)
        }
        report.line("   connexion encore ouverte ${LONGEST_CLOSE_MS / 1_000} s après l'arrêt")
    }

    companion object {
        private const val STEP_MS = 5L
        private const val SETTLE_MS = 2_000L
        private const val MEASURE_MS = 10_000L
        private const val STILL_MS = 700L
        private const val LONGEST_WAIT_MS = 15_000L
        private const val LONGEST_CLOSE_MS = 5_000L

        private val H264_25 = TrialVideo("h264 1080p25", "h264-1080p25.ts", 25)
        private val H264_50 = TrialVideo("h264 1080p50", "h264-1080p50.ts", 50)
        private val HEVC_50 = TrialVideo("hevc 1080p50", "hevc-1080p50.ts", 50)

        /** Until [painted] has not moved for a while: a late picture of a stream would pass for the first of the next. */
        suspend fun awaitStill(painted: () -> Long) {
            do {
                val before = painted()
                delay(STILL_MS)
            } while (painted() != before)
        }

        fun streams(server: StreamServer): List<Triple<String, TrialVideo, String>> = listOf(H264_25, H264_50, HEVC_50).flatMap {
            listOf(Triple("${it.name} TS", it, server.ts(it)), Triple("${it.name} HLS", it, server.hls(it)))
        }
    }
}
