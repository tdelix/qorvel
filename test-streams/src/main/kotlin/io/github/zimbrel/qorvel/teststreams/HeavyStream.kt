package io.github.zimbrel.qorvel.teststreams

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.BufferedSink
import java.io.ByteArrayOutputStream

/**
 * A TS stream with one H.264 track and a French sound, heavier than most providers serve, for what a player keeps of one to fill up
 * within seconds. Each picture is made up to its weight by a filler unit, which a decoder skips. Made a second at a time as it is sent,
 * never held whole, and without a length, as a channel comes. The same comes over HLS too, in segments of [SEGMENT_SECONDS].
 */
object HeavyStream {
    const val PATH = "/streams/heavy.ts"
    const val PLAYLIST_PATH = "/streams/heavy/index.m3u8"
    const val SECONDS = 40
    const val SEGMENT_SECONDS = 2

    /** Of picture, as the player keeps it; the sound and the packets come on top. */
    const val BYTES_PER_SECOND = 8 * 1024 * 1024

    private const val FRAME_TICKS = TsMuxer.CLOCK_HZ / H264TestVideo.FRAME_RATE
    private const val AUDIO_FRAMES_PER_PES = 8
    private const val AUDIO_PES_TICKS = AUDIO_FRAMES_PER_PES * TsMuxer.CLOCK_HZ * AacSilence.SAMPLES_PER_FRAME / AacSilence.SAMPLE_RATE
    private const val START_TICKS = TsMuxer.CLOCK_HZ

    private val colour = Yuv(145, 54, 34)

    /** The header of a filler unit, and what ends it. */
    private val fillerStart = byteArrayOf(0, 0, 0, 1, 12)
    private const val FILLER_END = 0x80

    /** Serves it at [PATH], and in segments at [PLAYLIST_PATH]; anything else is a 404. */
    fun dispatcher(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.url.encodedPath
            if (path == PLAYLIST_PATH) return MockResponse.Builder().addHeader("Content-Type", "application/vnd.apple.mpegurl").body(playlist()).build()
            val seconds = if (path == PATH) 0 until SECONDS else segments[path] ?: return MockResponse(code = 404)
            return MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Seconds(seconds)).onResponseEnd(SocketEffect.CloseSocket()).build()
        }
    }

    /** The seconds of each segment, by its path. */
    private val segments = (0 until SECONDS step SEGMENT_SECONDS).associate { from ->
        "${PLAYLIST_PATH.substringBeforeLast('/')}/segment$from.ts" to (from until from + SEGMENT_SECONDS)
    }

    private fun playlist() = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        appendLine("#EXT-X-TARGETDURATION:$SEGMENT_SECONDS")
        appendLine("#EXT-X-PLAYLIST-TYPE:VOD")
        segments.keys.forEach { path ->
            appendLine("#EXTINF:$SEGMENT_SECONDS.0,")
            appendLine(path)
        }
        appendLine("#EXT-X-ENDLIST")
    }

    private class Seconds(private val seconds: IntRange) : MockResponseBody {
        override val contentLength = -1L

        /** Ends with an exception once the client is gone, or the server closed. */
        override fun writeTo(sink: BufferedSink) {
            val muxer = TsMuxer(listOf("fra"))
            val sound = ByteArray(AUDIO_FRAMES_PER_PES * AacSilence.frame.size) { AacSilence.frame[it % AacSilence.frame.size] }
            val before = seconds.first * TsMuxer.CLOCK_HZ
            // The first packet of sound that begins in these seconds, whatever came of them before.
            var soundPts = START_TICKS + (before + AUDIO_PES_TICKS - 1) / AUDIO_PES_TICKS * AUDIO_PES_TICKS
            for (second in seconds) {
                muxer.tables()
                repeat(H264TestVideo.FRAME_RATE) { index ->
                    val pts = START_TICKS + (second * H264TestVideo.FRAME_RATE + index) * FRAME_TICKS
                    muxer.video(filled(H264TestVideo.accessUnit(index, idrPicId = second % 2, colour)), pts, keyFrame = index == 0)
                    while (soundPts < pts + FRAME_TICKS) {
                        muxer.audio(0, sound, soundPts)
                        soundPts += AUDIO_PES_TICKS
                    }
                }
                sink.write(muxer.take())
                sink.flush()
            }
        }

        private fun filled(accessUnit: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(BYTES_PER_SECOND / H264TestVideo.FRAME_RATE)
            out.write(accessUnit)
            out.write(fillerStart)
            out.write(ByteArray(BYTES_PER_SECOND / H264TestVideo.FRAME_RATE - out.size() - 1) { 0xFF.toByte() })
            out.write(FILLER_END)
            return out.toByteArray()
        }
    }
}
