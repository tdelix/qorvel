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
 * never held whole, and without a length, as a channel comes. The same comes over HLS too, in segments of [SEGMENT_SECONDS],
 * and with the sound in a playlist of its own, its segments far shorter than those of the picture.
 *
 * Its picture is too small for its weight: the decoder of a device refuses it. That of [WIDE_PATH] has the size and the weight of a
 * channel in high definition, and lasts.
 */
object HeavyStream {
    const val PATH = "/streams/heavy.ts"
    const val PLAYLIST_PATH = "/streams/heavy/index.m3u8"
    const val SECONDS = 40
    const val SEGMENT_SECONDS = 2

    /** The one whose sound comes apart, [SPLIT_SECONDS] of it. */
    const val SPLIT_PATH = "/streams/heavy/split.m3u8"
    const val SPLIT_SECONDS = 36
    const val PICTURE_SEGMENT_SECONDS = 6
    private const val SOUND_SEGMENT_SECONDS = 1

    /** What the paths of the segments of its picture start with. */
    const val PICTURE_SEGMENTS = "/streams/heavy/picture"
    private const val SOUND_SEGMENTS = "/streams/heavy/sound"

    /** The one a device plays, [WIDE_SECONDS] of it, made a picture at a time: its server may be in the memory that is measured. */
    const val WIDE_PATH = "/streams/heavy/wide.ts"
    const val WIDE_SECONDS = 900
    const val WIDE_BYTES_PER_SECOND = 2 * 1024 * 1024

    /** Of picture, as the player keeps it; the sound and the packets come on top. */
    const val BYTES_PER_SECOND = 8 * 1024 * 1024

    private const val FRAME_TICKS = TsMuxer.CLOCK_HZ / H264TestVideo.FRAME_RATE
    private const val AUDIO_FRAMES_PER_PES = 8
    private const val AUDIO_PES_TICKS = AUDIO_FRAMES_PER_PES * TsMuxer.CLOCK_HZ * AacSilence.SAMPLES_PER_FRAME / AacSilence.SAMPLE_RATE
    private const val START_TICKS = TsMuxer.CLOCK_HZ

    /** What each of its seconds takes to come at least: a segment that came at once would be over before the connections at the server are counted. */
    private const val SECOND_TAKES_MS = 100L

    private val colour = Yuv(145, 54, 34)

    /** The header of a filler unit, and what ends it. */
    private val fillerStart = byteArrayOf(0, 0, 0, 1, 12)
    private const val FILLER_END = 0x80

    /** Serves it at [PATH], in segments at [PLAYLIST_PATH], and at [SPLIT_PATH], the wide one at [WIDE_PATH]; anything else is a 404. */
    fun dispatcher(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.url.encodedPath
            playlists[path]?.let { return MockResponse.Builder().addHeader("Content-Type", "application/vnd.apple.mpegurl").body(it).build() }
            val seconds = when (path) {
                PATH -> Seconds(0 until SECONDS)
                WIDE_PATH -> Seconds(0 until WIDE_SECONDS, isWide = true)
                else -> segments[path] ?: return MockResponse(code = 404)
            }
            // Without a length, the end of a segment is that of its connection.
            return MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(seconds).onResponseEnd(SocketEffect.CloseSocket()).build()
        }
    }

    private val together = segmentsOf("/streams/heavy/segment", SECONDS, SEGMENT_SECONDS) { Seconds(it) }
    private val picture = segmentsOf(PICTURE_SEGMENTS, SPLIT_SECONDS, PICTURE_SEGMENT_SECONDS) { Seconds(it, withSound = false) }
    private val sound = segmentsOf(SOUND_SEGMENTS, SPLIT_SECONDS, SOUND_SEGMENT_SECONDS) { Seconds(it, withPicture = false) }
    private val segments = together + picture + sound

    private val playlists = mapOf(
        PLAYLIST_PATH to playlist(together.keys, SEGMENT_SECONDS),
        "$PICTURE_SEGMENTS.m3u8" to playlist(picture.keys, PICTURE_SEGMENT_SECONDS),
        "$SOUND_SEGMENTS.m3u8" to playlist(sound.keys, SOUND_SEGMENT_SECONDS),
        SPLIT_PATH to listOf(
            "#EXTM3U",
            "#EXT-X-VERSION:3",
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"sound\",LANGUAGE=\"fra\",NAME=\"fra\",DEFAULT=YES,AUTOSELECT=YES,URI=\"$SOUND_SEGMENTS.m3u8\"",
            "#EXT-X-STREAM-INF:BANDWIDTH=${BYTES_PER_SECOND * 8},CODECS=\"avc1.42C01E,mp4a.40.2\",AUDIO=\"sound\"",
            "$PICTURE_SEGMENTS.m3u8",
        ).joinToString("\n", postfix = "\n"),
    )

    /** What each segment of [lasting] seconds holds, by its path. */
    private fun segmentsOf(path: String, seconds: Int, lasting: Int, holds: (IntRange) -> Seconds) =
        (0 until seconds step lasting).associate { from -> "$path$from.ts" to holds(from until from + lasting) }

    private fun playlist(segments: Set<String>, lasting: Int) = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        appendLine("#EXT-X-TARGETDURATION:$lasting")
        appendLine("#EXT-X-PLAYLIST-TYPE:VOD")
        segments.forEach { path ->
            appendLine("#EXTINF:$lasting.0,")
            appendLine(path)
        }
        appendLine("#EXT-X-ENDLIST")
    }

    private class Seconds(
        private val seconds: IntRange,
        private val withPicture: Boolean = true,
        private val withSound: Boolean = true,
        private val isWide: Boolean = false,
    ) : MockResponseBody {
        override val contentLength = -1L
        private val bytesPerPicture = (if (isWide) WIDE_BYTES_PER_SECOND else BYTES_PER_SECOND) / H264TestVideo.FRAME_RATE

        /** Ends with an exception once the client is gone, or the server closed. */
        override fun writeTo(sink: BufferedSink) {
            val muxer = TsMuxer(if (withSound) listOf("fra") else emptyList(), withVideo = withPicture)
            val sound = ByteArray(AUDIO_FRAMES_PER_PES * AacSilence.frame.size) { AacSilence.frame[it % AacSilence.frame.size] }
            val before = seconds.first * TsMuxer.CLOCK_HZ
            // The first packet of sound that begins in these seconds, whatever came of them before.
            var soundPts = START_TICKS + (before + AUDIO_PES_TICKS - 1) / AUDIO_PES_TICKS * AUDIO_PES_TICKS
            for (second in seconds) {
                muxer.tables()
                repeat(H264TestVideo.FRAME_RATE) { index ->
                    val pts = START_TICKS + (second * H264TestVideo.FRAME_RATE + index) * FRAME_TICKS
                    if (withPicture) muxer.video(filled(accessUnit(index, idrPicId = second % 2)), pts, keyFrame = index == 0)
                    while (withSound && soundPts < pts + FRAME_TICKS) {
                        muxer.audio(0, sound, soundPts)
                        soundPts += AUDIO_PES_TICKS
                    }
                    if (isWide) sink.write(muxer.take())
                }
                sink.write(muxer.take())
                sink.flush()
                Thread.sleep(SECOND_TAKES_MS)
            }
        }

        private fun accessUnit(index: Int, idrPicId: Int) =
            if (isWide) H264TestVideo.wideAccessUnit(index, idrPicId) else H264TestVideo.accessUnit(index, idrPicId, colour)

        private fun filled(accessUnit: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(bytesPerPicture)
            out.write(accessUnit)
            out.write(fillerStart)
            out.write(ByteArray(bytesPerPicture - out.size() - 1) { 0xFF.toByte() })
            out.write(FILLER_END)
            return out.toByteArray()
        }
    }
}
