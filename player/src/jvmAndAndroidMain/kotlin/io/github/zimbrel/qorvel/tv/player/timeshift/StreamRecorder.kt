package io.github.zimbrel.qorvel.tv.player.timeshift

import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark as ClockMark
import kotlin.time.TimeSource

/** How a recording ended, other than by the cancellation of its scope. */
sealed interface RecordingEnd {
    /** The stream itself ended: an HLS playlist said so. */
    data object Ended : RecordingEnd

    /** A stream the buffer cannot hold: its sound apart from its picture, fragmented MP4 segments, or no clock. */
    data object Unsupported : RecordingEnd

    /** A newer play took the stream's turn. */
    data object Replaced : RecordingEnd

    /** The provider answered [status], or the network stayed cut after the last try ([status] null). */
    data class Failed(val status: Int?) : RecordingEnd
}

/**
 * The one reader of the network while the pause buffer is on: it reads the stream on its own thread and writes it to [ring], whether
 * anything plays it or not. A TS stream is cut into segments of [SEGMENT_LENGTH] by its own clock; an HLS stream is the variant that
 * fits [maxPixels], its TS segments written one by one.
 *
 * Each connection waits for its turn at [gate] — never beside a connection of another play, the one before closed first, even its
 * own after a cut — and for its start at the gate's pacer. A cut is followed by a new connection [RETRY_STEP] later, then twice that,
 * then the recording fails; a stream that gave something since starts the count again. A status is never asked again. Everything
 * stops with the scope of the caller: no service, nothing left running once it is cancelled.
 *
 * @param okHttp the app's client; the recorder's own keeps no connection once done with it, and never tries a request again by
 * itself: a panel may count an idle connection as a second stream.
 * @param timeSource measures what a cut lost.
 * @param pause waits between two tries, and between two readings of a live HLS playlist.
 */
class StreamRecorder(
    okHttp: OkHttpClient,
    private val gate: StreamGate,
    private val ring: SegmentRing,
    private val maxPixels: Long?,
    private val dispatcher: CoroutineDispatcher,
    private val defaultUserAgent: String,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val pause: suspend (Duration) -> Unit = { delay(it) },
) {
    private val http = okHttp.newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .retryOnConnectionFailure(false)
        .build()

    /** Records [item] in the turn of play [ticket] until the stream ends, fails, or the scope is cancelled. */
    suspend fun record(item: PlaybackItem, ticket: Long): RecordingEnd {
        val url = item.url.toHttpUrlOrNull() ?: return RecordingEnd.Failed(null)
        return Recording(url, item.headers, ticket).run()
    }

    private class StatusException(val status: Int, val url: HttpUrl) : IOException("status $status")

    private class Stop(val end: RecordingEnd) : Exception()

    private inner class Recording(private val url: HttpUrl, private val headers: Map<String, String>, private val ticket: Long) {
        private val timeline = PcrTimeline()
        private var failures = 0
        private var cutAt: ClockMark? = null
        private var gap = Duration.ZERO
        private var isTs = false
        private var media: HttpUrl? = null
        private var nextSequence: Long? = null

        /** The media playlist the first answer gave, read rather than asked for again. */
        private var firstMedia: HlsPlaylist.Media? = null

        // The TS segment under way.
        private var out: OutputStream? = null
        private var segmentStart = Duration.ZERO
        private val marks = mutableListOf<TimeMark>()
        private var clockSeen = false
        private var bytesWithoutClock = 0L

        suspend fun run(): RecordingEnd = try {
            tryAgainAfterCuts()
        } finally {
            // Cancelled, or given up as unsupported, with a segment under way.
            out?.close()
            out = null
        }

        private suspend fun tryAgainAfterCuts(): RecordingEnd {
            while (true) {
                try {
                    return attempt()
                } catch (stop: Stop) {
                    return stop.end
                } catch (_: StreamGate.ReplacedException) {
                    return RecordingEnd.Replaced
                } catch (e: StatusException) {
                    currentCoroutineContext().ensureActive()
                    gate.pacer.failed(e.url.host, e.url.port, e.status)
                    return RecordingEnd.Failed(e.status)
                } catch (_: IOException) {
                    currentCoroutineContext().ensureActive()
                }
                if (isTs) {
                    commitTs()
                    timeline.restart()
                }
                if (cutAt == null) cutAt = timeSource.markNow()
                if (++failures > MOST_RETRIES) return RecordingEnd.Failed(null)
                pause(RETRY_STEP * failures)
            }
        }

        /** One connection for a TS stream, or the playlists and segments of an HLS stream; returns only at its end. */
        private suspend fun attempt(): RecordingEnd {
            val known = media
            if (known != null) return recordHls(known)
            val playlist = connect(url) { response ->
                val source = response.body.source()
                if (!source.rangeEquals(0, PLAYLIST_HEAD)) {
                    isTs = true
                    throw Stop(recordTs(source))
                }
                HlsPlaylist.parse(source.readUtf8())
            }
            val chosen = when (playlist) {
                is HlsPlaylist.Multivariant -> {
                    val variant = chooseVariant(playlist.variants, maxPixels) ?: return RecordingEnd.Unsupported
                    if (variant.audioGroup in playlist.separateSounds) return RecordingEnd.Unsupported
                    url.resolve(variant.uri) ?: return RecordingEnd.Unsupported
                }
                is HlsPlaylist.Media -> url.also { firstMedia = playlist }
            }
            media = chosen
            return recordHls(chosen)
        }

        private suspend fun recordHls(media: HttpUrl): RecordingEnd {
            while (true) {
                val playlist = firstMedia?.also { firstMedia = null } ?: connect(media) { HlsPlaylist.parse(it.body.source().readUtf8()) }
                if (playlist !is HlsPlaylist.Media || playlist.fragmented) return RecordingEnd.Unsupported
                val next = nextSequence ?: playlist.segments.takeLast(START_SEGMENTS).firstOrNull()?.sequence ?: 0L
                for (segment in playlist.segments.filter { it.sequence >= next }) {
                    val address = media.resolve(segment.uri) ?: return RecordingEnd.Unsupported
                    connect(address) { response ->
                        FileOutputStream(ring.nextFile()).use { file -> response.body.source().inputStream().copyTo(file) }
                    }
                    delivered()
                    ring.commit(segment.duration, gapBefore = takeGap())
                    nextSequence = segment.sequence + 1
                }
                if (nextSequence == null) nextSequence = next
                if (playlist.ended) return RecordingEnd.Ended
                pause(playlist.targetDuration)
            }
        }

        /** Reads a TS stream to its end, which is a cut: a live stream does not end. */
        private fun recordTs(source: BufferedSource): RecordingEnd {
            val buffer = ByteArray(READ_SIZE)
            while (true) {
                val read = source.read(buffer)
                if (read < 0) throw IOException("stream ended")
                if (out == null) out = FileOutputStream(ring.nextFile())
                delivered()
                out!!.write(buffer, 0, read)
                val found = timeline.read(buffer, 0, read)
                if (found.isNotEmpty()) clockSeen = true
                marks += found
                if (!clockSeen) {
                    bytesWithoutClock += read
                    if (bytesWithoutClock > MOST_BYTES_WITHOUT_CLOCK) return RecordingEnd.Unsupported
                }
                if (timeline.now - segmentStart >= SEGMENT_LENGTH) commitTs()
            }
        }

        /** Keeps the TS segment under way, if anything was written to it. */
        private fun commitTs() {
            val file = out ?: return
            file.close()
            out = null
            ring.commit(timeline.now - segmentStart, marks.toList(), takeGap())
            segmentStart = timeline.now
            marks.clear()
        }

        /** The stream gave something: the tries start again, and what the cut lost goes to the next segment. */
        private fun delivered() {
            failures = 0
            cutAt?.let { gap = it.elapsedNow() }
            cutAt = null
        }

        private fun takeGap(): Duration = gap.also { gap = Duration.ZERO }

        /** Opens [address] in the play's turn, spaced from the requests to its server, and closes it before giving the turn back. */
        private suspend fun <T> connect(address: HttpUrl, use: (Response) -> T): T {
            runInterruptible(dispatcher) { gate.enter(ticket) }
            try {
                gate.pacer.spaced(address.host, address.port)
                val request = Request.Builder().url(address).apply {
                    headers.forEach { (name, value) -> header(name, value) }
                    if (headers.keys.none { it.equals(USER_AGENT, ignoreCase = true) }) header(USER_AGENT, defaultUserAgent)
                }.build()
                val call = http.newCall(request)
                return coroutineScope {
                    // A blocked read sees no interruption: cancelling the call makes it fail.
                    val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
                    try {
                        runInterruptible(dispatcher) {
                            call.execute().use { response ->
                                if (!response.isSuccessful) throw StatusException(response.code, address)
                                use(response)
                            }
                        }
                    } finally {
                        watcher.cancel()
                    }
                }
            } finally {
                gate.leave(ticket)
            }
        }
    }

    private companion object {
        /** Long enough to keep the files few, short enough for the newest to be written soon. */
        val SEGMENT_LENGTH = 2.seconds
        val RETRY_STEP = 1.seconds
        const val MOST_RETRIES = 2

        /** Far more than a stream carries between two clocks, which come every 100 ms at most. */
        const val MOST_BYTES_WITHOUT_CLOCK = 2L * 1024 * 1024
        const val READ_SIZE = 64 * 1024

        /** Players start this many segments from the end of a live playlist. */
        const val START_SEGMENTS = 3
        const val USER_AGENT = "User-Agent"
        val PLAYLIST_HEAD = "#EXTM3U".encodeUtf8()
    }
}
