package io.github.zimbrel.qorvel.teststreams

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.Buffer
import okio.BufferedSink
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A generated test stream: [path] is the file or the HLS multivariant playlist on the local server. */
class TestStream(val name: String, val kind: Kind, val path: String) {
    enum class Kind { TS, HLS, MKV }
}

/**
 * Test streams generated in memory, never read from a real source nor written to the repository,
 * each with its own colour, one H.264 track and two AAC tracks, French then English:
 * - two plain TS streams, the three tracks muxed together;
 * - two HLS streams: a multivariant playlist, one video rendition and one audio rendition
 *   (`EXT-X-MEDIA`) per language, each a media playlist of TS segments. Media3 reads TS segments in
 *   HLS mode, where it keeps one track per stream type: two AAC tracks muxed in one segment would
 *   expose the first language only.
 * Served to a MockWebServer by [dispatcher]. Beside them, [hlsMuxed] carries its picture and one sound together in each segment.
 */
object TestStreams {
    val ts: List<TestStream> = listOf(
        TestStream("ts-red", TestStream.Kind.TS, "/streams/ts-red.ts"),
        TestStream("ts-green", TestStream.Kind.TS, "/streams/ts-green.ts"),
    )
    val hls: List<TestStream> = listOf(
        TestStream("hls-blue", TestStream.Kind.HLS, "/streams/hls-blue/index.m3u8"),
        TestStream("hls-grey", TestStream.Kind.HLS, "/streams/hls-grey/index.m3u8"),
    )

    /**
     * An HLS stream whose segments carry the picture and the French sound together, as most providers serve them: one variant,
     * three segments. Not in [hls] nor [all], whose streams each offer a sound per language.
     */
    val hlsMuxed = TestStream("hls-muxed", TestStream.Kind.HLS, "/streams/hls-muxed/index.m3u8")

    /** The red one with French DVB subtitles: a white box from [SUBTITLE_FROM] to [SUBTITLE_TO] seconds. */
    val subtitledByImages = TestStream("ts-subtitled", TestStream.Kind.TS, "/streams/ts-subtitled.ts")

    /** The red one with French teletext subtitles at the same times: libVLC reads them, Media3 does not offer them. */
    val subtitledByTeletext = TestStream("ts-teletext", TestStream.Kind.TS, "/streams/ts-teletext.ts")

    /** A French WebVTT rendition beside the picture: [SUBTITLE_TEXT] at the same times. */
    val subtitledByText = TestStream("hls-subtitled", TestStream.Kind.HLS, "/streams/hls-subtitled/index.m3u8")

    /** The same, marked as to be shown to whoever asks for nothing. */
    val subtitledByDefault = TestStream("hls-subtitled", TestStream.Kind.HLS, "/streams/hls-subtitled/default.m3u8")

    /** The red one as a movie comes, in a Matroska file: it says how long it is, and where to go in it. In neither list above. */
    val movie = TestStream("mkv-red", TestStream.Kind.MKV, "/streams/mkv-red.mkv")

    /**
     * The same two kinds, the picture and the French sound together, for [LONG_SECONDS]: a channel that plays on without being opened
     * again. In neither list above, and made only once one is asked for.
     */
    val longHls = TestStream("hls-long", TestStream.Kind.HLS, "$LONG_DIRECTORY/hls/index.m3u8")
    val longTs = TestStream("ts-long", TestStream.Kind.TS, "$LONG_DIRECTORY/ts-long.ts")

    const val LONG_SECONDS = 330

    /** What the paths of the two start with. */
    const val LONG_DIRECTORY = "/streams/long"

    /** The red one for [LASTING_SECONDS]: for what takes longer than the few seconds of the others. Not in [ts], and made only once asked for. */
    val lastingTs = TestStream("ts-lasting", TestStream.Kind.TS, "/streams/ts-lasting.ts")

    /** The same, with its two sounds and French subtitles by images. */
    val lastingWithTracks = TestStream("ts-lasting-tracks", TestStream.Kind.TS, "/streams/ts-lasting-tracks.ts")

    const val LASTING_SECONDS = 60

    const val SUBTITLE_FROM = 1
    const val SUBTITLE_TO = 3
    const val SUBTITLE_TEXT = "Bonsoir à tous"

    val all: List<TestStream> get() = ts + hls

    const val TS_SECONDS = 4
    const val MOVIE_SECONDS = 12
    const val HLS_SEGMENT_SECONDS = 2
    const val HLS_SEGMENTS = 3
    val AUDIO_LANGUAGES = listOf("fra", "eng")

    private val colours = mapOf(
        "ts-red" to Yuv(81, 90, 240),
        "ts-green" to Yuv(145, 54, 34),
        "hls-blue" to Yuv(41, 240, 110),
        "hls-grey" to Yuv(128, 128, 128),
        "hls-muxed" to Yuv(210, 16, 146),
        "hls-long" to Yuv(41, 240, 110),
        "ts-long" to Yuv(81, 90, 240),
        "ts-lasting" to Yuv(81, 90, 240),
    )

    private const val TS_MIME = "video/mp2t"
    private const val MKV_MIME = "video/x-matroska"
    private const val HLS_MIME = "application/vnd.apple.mpegurl"
    private const val HLS_VIDEO = "video"
    private const val HLS_AUDIO_GROUP = "audio"

    /** H.264 Constrained Baseline level 3.0 (`H264TestVideo`), AAC-LC (`AacSilence`). */
    private const val HLS_CODECS = "avc1.42C01E,mp4a.40.2"
    private const val HLS_BANDWIDTH = 200_000

    /** Every served path and its bytes, generated once per process. */
    private val files: Map<String, Pair<String, ByteArray>> by lazy {
        buildMap {
            ts.forEach { stream ->
                put(stream.path, TS_MIME to TestStreamWriter.write(colours.getValue(stream.name), TS_SECONDS, TS_SECONDS).single())
            }
            put(movie.path, MKV_MIME to MkvMovie.write(colours.getValue("ts-red"), MOVIE_SECONDS))
            put(subtitledByImages.path, TS_MIME to TestStreamWriter.write(colours.getValue("ts-red"), TS_SECONDS, TS_SECONDS, subtitles = DvbSubtitle.track("fra")).single())
            put(subtitledByTeletext.path, TS_MIME to TestStreamWriter.write(colours.getValue("ts-red"), TS_SECONDS, TS_SECONDS, subtitles = TeletextSubtitle.track("fra", "Bonsoir")).single())
            textSubtitles(subtitledByText.path.substringBeforeLast('/'))
            hls.forEach { stream ->
                val directory = stream.path.substringBeforeLast('/')
                val colour = colours.getValue(stream.name)
                val seconds = HLS_SEGMENTS * HLS_SEGMENT_SECONDS
                val renditions = mapOf(HLS_VIDEO to TestStreamWriter.write(colour, seconds, HLS_SEGMENT_SECONDS, audioLanguages = emptyList())) +
                    AUDIO_LANGUAGES.associate { language ->
                        audioRendition(language) to
                            TestStreamWriter.write(colour, seconds, HLS_SEGMENT_SECONDS, video = false, audioLanguages = listOf(language))
                    }
                renditions.forEach { (rendition, segments) ->
                    segments.forEachIndexed { index, bytes -> put("$directory/$rendition/segment$index.ts", TS_MIME to bytes) }
                    put("$directory/$rendition/index.m3u8", HLS_MIME to mediaPlaylist(segments.size).toByteArray(Charsets.UTF_8))
                }
                put(stream.path, HLS_MIME to multivariantPlaylist().toByteArray(Charsets.UTF_8))
            }
            muxed(hlsMuxed, HLS_SEGMENTS * HLS_SEGMENT_SECONDS)
        }
    }

    private val longFiles: Map<String, Pair<String, ByteArray>> by lazy {
        buildMap {
            muxed(longHls, LONG_SECONDS)
            put(longTs.path, TS_MIME to TestStreamWriter.write(colours.getValue(longTs.name), LONG_SECONDS, LONG_SECONDS, audioLanguages = AUDIO_LANGUAGES.take(1)).single())
        }
    }

    private val lasting: Pair<String, ByteArray> by lazy {
        TS_MIME to TestStreamWriter.write(colours.getValue(lastingTs.name), LASTING_SECONDS, LASTING_SECONDS, audioLanguages = AUDIO_LANGUAGES.take(1)).single()
    }

    private val lastingTracks: Pair<String, ByteArray> by lazy {
        TS_MIME to TestStreamWriter.write(colours.getValue(lastingTs.name), LASTING_SECONDS, LASTING_SECONDS, subtitles = DvbSubtitle.track("fra")).single()
    }

    private val films = ConcurrentHashMap<MkvIndex, ByteArray>()

    /** A Matroska file of [LONG_SECONDS], a cluster and a key picture a second, its index where [index] says. Made once each is asked for. */
    fun film(index: MkvIndex): ByteArray = films.getOrPut(index) { MkvMovie.write(colours.getValue(longTs.name), LONG_SECONDS, index) }

    /** Makes the long streams now, some 7 MB, for the first one to ask for them not to wait. */
    fun makeLongStreams() {
        longFiles.size
    }

    private fun file(path: String) = when {
        path == lastingTs.path -> lasting
        path == lastingWithTracks.path -> lastingTracks
        path.startsWith(LONG_DIRECTORY) -> longFiles[path]
        else -> files[path]
    }

    /** Serves every stream; anything else is a 404. */
    fun dispatcher(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val (mime, bytes) = file(request.url.encodedPath) ?: return MockResponse(code = 404)
            return MockResponse.Builder()
                .addHeader("Content-Type", mime)
                .body(Buffer().write(bytes))
                .build()
        }
    }

    /**
     * As [dispatcher], but what plays comes as a live channel does, little by little: at [speed] times the pace it is watched at, less
     * than 1 for a server that does not keep up. Without a length, as a stream that has no end: a player would look for the end of a file.
     */
    fun pacedDispatcher(speed: Double): Dispatcher = object : Dispatcher() {
        private val whole = dispatcher()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.url.encodedPath
            val response = whole.dispatch(request)
            if (!path.endsWith(".ts") || response.code != 200) return response
            val seconds = when {
                path.substringAfterLast('/').startsWith("segment") -> HLS_SEGMENT_SECONDS
                path == longTs.path -> LONG_SECONDS
                path == lastingTs.path || path == lastingWithTracks.path -> LASTING_SECONDS
                else -> TS_SECONDS
            }
            val bytes = file(path)!!.second
            val perPeriod = (bytes.size * PACE_MS * speed / (seconds * 1_000)).toLong().coerceAtLeast(1)
            return response.newBuilder().chunkedBody(Buffer().write(bytes), PACED_CHUNK).throttleBody(perPeriod, PACE_MS, TimeUnit.MILLISECONDS).build()
        }
    }

    private const val PACE_MS = 50L
    private const val PACED_CHUNK = 1024

    /** How a stream that breaks off goes on: its connection left open, or closed. */
    enum class Stall {
        /** Nothing comes any more. */
        SILENT,

        /** [TRICKLE_BYTES] every [TRICKLE_EVERY_MS], none of them a picture: about 120 kbit/s, far too little for a video. */
        TRICKLE,

        /** The answer ends there, as that of a server that drops the stream. */
        CUT,
    }

    const val TRICKLE_BYTES = 8 * TsMuxer.PACKET_SIZE
    const val TRICKLE_EVERY_MS = 100L

    /**
     * As [dispatcher], but the first answer of [stream]'s pictures breaks off halfway, as [stall] says, and, unless it is [Stall.CUT],
     * keeps its connection open until the client closes it: the TS file itself, or the second segment of the video of an HLS stream.
     * Every later answer is whole, unless it breaks off [everyTime].
     */
    fun stallingDispatcher(stream: TestStream, stall: Stall, everyTime: Boolean = false): Dispatcher = object : Dispatcher() {
        private val whole = dispatcher()
        private val stalled = AtomicBoolean()
        private val closed = AtomicBoolean()
        private val path = if (stream.kind == TestStream.Kind.TS) stream.path else "${stream.path.substringBeforeLast('/')}/$HLS_VIDEO/segment1.ts"

        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.url.encodedPath != path || (!stalled.compareAndSet(false, true) && !everyTime)) return whole.dispatch(request)
            val (mime, bytes) = file(path)!!
            return MockResponse.Builder().addHeader("Content-Type", mime).body(BreakingOff(bytes.copyOf(bytes.size / 2), stall, closed)).build()
        }

        // The server closes: what still breaks off ends, rather than hold it.
        override fun close() = closed.set(true)
    }

    /** What is at [path], as a server of files gives it: the part of it [range] asks for, the whole without one. */
    fun inParts(path: String, range: String?): MockResponse {
        val (mime, bytes) = file(path)!!
        val answer = MockResponse.Builder().addHeader("Content-Type", mime)
        val (from, to) = range?.substringAfter("bytes=")?.split('-') ?: return answer.body(Buffer().write(bytes)).build()
        val first = from.toInt()
        if (first >= bytes.size) return MockResponse(code = 416)
        val last = to.toIntOrNull()?.coerceAtMost(bytes.lastIndex) ?: bytes.lastIndex
        return answer.code(206).addHeader("Content-Range", "bytes $first-$last/${bytes.size}").body(Buffer().write(bytes, first, last - first + 1)).build()
    }

    /** The first half of what is at [path], the connection then lost in the midst of the answer: unlike [Stall.CUT], a client reads it as a failure. */
    fun lostMidway(path: String): MockResponse {
        val (mime, bytes) = files.getValue(path)
        return MockResponse.Builder().addHeader("Content-Type", mime).chunkedBody(Buffer().write(bytes), PACED_CHUNK).onResponseBody(SocketEffect.CloseSocket()).build()
    }

    /** Sends [first], then goes on as [stall] says until the client goes, or the server is [closed]. */
    private class BreakingOff(private val first: ByteArray, private val stall: Stall, private val closed: AtomicBoolean) : MockResponseBody {
        override val contentLength = -1L

        override fun writeTo(sink: BufferedSink) {
            sink.write(first)
            sink.flush()
            if (stall == Stall.CUT) return
            try {
                repeat(LONGEST_STALL_MS.div(TRICKLE_EVERY_MS).toInt()) {
                    if (closed.get()) return
                    Thread.sleep(TRICKLE_EVERY_MS)
                    if (stall == Stall.TRICKLE) {
                        sink.write(NULL_PACKETS)
                        sink.flush()
                    }
                }
            } catch (e: InterruptedException) {
                throw InterruptedIOException(e.message)
            }
        }

        private companion object {
            /** Longer than any test waits for it. */
            const val LONGEST_STALL_MS = 40_000L

            /** Packets of the null PID, which a demuxer reads and throws away. */
            val NULL_PACKETS = ByteArray(TRICKLE_BYTES) { index ->
                when (index % TsMuxer.PACKET_SIZE) {
                    0 -> 0x47
                    1 -> 0x1F
                    3 -> 0x10
                    else -> 0xFF
                }.toByte()
            }
        }
    }

    private fun MutableMap<String, Pair<String, ByteArray>>.textSubtitles(directory: String) {
        val video = TestStreamWriter.write(colours.getValue("hls-blue"), TS_SECONDS, TS_SECONDS).single()
        fun text(path: String, vararg lines: String) = put("$directory/$path", HLS_MIME to lines.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8))
        fun media(path: String, segment: String) =
            text(path, "#EXTM3U", "#EXT-X-VERSION:3", "#EXT-X-TARGETDURATION:$TS_SECONDS", "#EXT-X-PLAYLIST-TYPE:VOD", "#EXTINF:$TS_SECONDS.0,", segment, "#EXT-X-ENDLIST")
        put("$directory/video.ts", TS_MIME to video)
        media("video.m3u8", "video.ts")
        media("text.m3u8", "text.vtt")
        text("text.vtt", "WEBVTT", "X-TIMESTAMP-MAP=MPEGTS:90000,LOCAL:00:00:00.000", "", "00:0$SUBTITLE_FROM.000 --> 00:0$SUBTITLE_TO.000", SUBTITLE_TEXT)
        for ((path, default) in listOf("index.m3u8" to "NO", "default.m3u8" to "YES")) text(
            path, "#EXTM3U", "#EXT-X-VERSION:3",
            "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"text\",LANGUAGE=\"fr\",NAME=\"fr\",DEFAULT=$default,AUTOSELECT=YES,URI=\"text.m3u8\"",
            "#EXT-X-STREAM-INF:BANDWIDTH=$HLS_BANDWIDTH,CODECS=\"$HLS_CODECS\",SUBTITLES=\"text\"", "video.m3u8",
        )
    }

    private fun audioRendition(language: String) = "audio-$language"

    /** One variant whose segments carry the picture and the French sound together. */
    private fun MutableMap<String, Pair<String, ByteArray>>.muxed(stream: TestStream, seconds: Int) {
        val directory = stream.path.substringBeforeLast('/')
        val segments = TestStreamWriter.write(colours.getValue(stream.name), seconds, HLS_SEGMENT_SECONDS, audioLanguages = AUDIO_LANGUAGES.take(1))
        segments.forEachIndexed { index, bytes -> put("$directory/$HLS_VIDEO/segment$index.ts", TS_MIME to bytes) }
        put("$directory/$HLS_VIDEO/index.m3u8", HLS_MIME to mediaPlaylist(segments.size).toByteArray(Charsets.UTF_8))
        val resolution = "${H264TestVideo.WIDTH}x${H264TestVideo.HEIGHT}"
        val playlist = listOf(
            "#EXTM3U",
            "#EXT-X-VERSION:3",
            "#EXT-X-STREAM-INF:BANDWIDTH=$HLS_BANDWIDTH,RESOLUTION=$resolution,CODECS=\"$HLS_CODECS\"",
            "$HLS_VIDEO/index.m3u8",
        ).joinToString("\n", postfix = "\n")
        put("$directory/index.m3u8", HLS_MIME to playlist.toByteArray(Charsets.UTF_8))
    }

    /** One video variant and one audio rendition per language, the first one the default. */
    private fun multivariantPlaylist(): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        AUDIO_LANGUAGES.forEachIndexed { index, language ->
            val default = if (index == 0) "YES" else "NO"
            appendLine(
                "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"$HLS_AUDIO_GROUP\",LANGUAGE=\"$language\",NAME=\"$language\"," +
                    "DEFAULT=$default,AUTOSELECT=YES,URI=\"${audioRendition(language)}/index.m3u8\"",
            )
        }
        val resolution = "${H264TestVideo.WIDTH}x${H264TestVideo.HEIGHT}"
        appendLine(
            "#EXT-X-STREAM-INF:BANDWIDTH=$HLS_BANDWIDTH,RESOLUTION=$resolution,CODECS=\"$HLS_CODECS\",AUDIO=\"$HLS_AUDIO_GROUP\"",
        )
        appendLine("$HLS_VIDEO/index.m3u8")
    }

    private fun mediaPlaylist(segments: Int): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        appendLine("#EXT-X-TARGETDURATION:$HLS_SEGMENT_SECONDS")
        appendLine("#EXT-X-MEDIA-SEQUENCE:0")
        appendLine("#EXT-X-PLAYLIST-TYPE:VOD")
        repeat(segments) { index ->
            appendLine("#EXTINF:$HLS_SEGMENT_SECONDS.0,")
            appendLine("segment$index.ts")
        }
        appendLine("#EXT-X-ENDLIST")
    }
}

/** Lays video and audio out on one timeline and cuts it into segments that each start on an IDR. */
internal object TestStreamWriter {
    private const val FRAME_RATE = H264TestVideo.FRAME_RATE
    private const val FRAME_TICKS = TsMuxer.CLOCK_HZ / FRAME_RATE
    private const val AUDIO_FRAME_TICKS = TsMuxer.CLOCK_HZ * AacSilence.SAMPLES_PER_FRAME / AacSilence.SAMPLE_RATE
    private const val AUDIO_FRAMES_PER_PES = 8

    /** Timestamps start past zero, as broadcast streams do: the PCR runs ahead of the first PTS. */
    private const val START_TICKS = TsMuxer.CLOCK_HZ

    fun write(
        colour: Yuv,
        seconds: Int,
        segmentSeconds: Int,
        video: Boolean = true,
        audioLanguages: List<String> = TestStreams.AUDIO_LANGUAGES,
        subtitles: BroadcastSubtitles? = null,
    ): List<ByteArray> {
        require(seconds % segmentSeconds == 0) { "whole segments only" }
        val muxer = TsMuxer(audioLanguages, withVideo = video, subtitles)
        val boundaries = mutableListOf<Int>()
        val frames = seconds * FRAME_RATE
        val audioFrames = audioFramesBefore(frames)
        var audioFrame = 0
        for (frame in 0 until frames) {
            val pts = START_TICKS + frame * FRAME_TICKS
            val indexInGop = frame % FRAME_RATE // one IDR per second
            if (frame % (segmentSeconds * FRAME_RATE) == 0) {
                boundaries += muxer.mark()
                muxer.tables()
            }
            if (video) muxer.video(H264TestVideo.accessUnit(indexInGop, idrPicId = (frame / FRAME_RATE) % 2, colour), pts, indexInGop == 0)
            if (subtitles != null) {
                if (frame == TestStreams.SUBTITLE_FROM * FRAME_RATE) muxer.subtitle(subtitles.shown, pts)
                if (frame == TestStreams.SUBTITLE_TO * FRAME_RATE) muxer.subtitle(subtitles.nothing, pts)
            }
            // The audio that starts before the next picture, a few ADTS frames to a PES.
            while (audioFrame < audioFrames && START_TICKS + audioFrame * AUDIO_FRAME_TICKS < pts + FRAME_TICKS) {
                val count = minOf(AUDIO_FRAMES_PER_PES, audioFrames - audioFrame)
                val payload = ByteArray(count * AacSilence.frame.size) { AacSilence.frame[it % AacSilence.frame.size] }
                val audioPts = START_TICKS + audioFrame * AUDIO_FRAME_TICKS
                audioLanguages.indices.forEach { muxer.audio(it, payload, audioPts) }
                audioFrame += count
            }
        }
        val bytes = muxer.bytes()
        return boundaries.indices.map { index ->
            bytes.copyOfRange(boundaries[index], boundaries.getOrElse(index + 1) { bytes.size })
        }
    }

    /** Number of audio frames that start before the end of [videoFrames] pictures. */
    private fun audioFramesBefore(videoFrames: Int): Int {
        val end = videoFrames * FRAME_TICKS
        return ((end + AUDIO_FRAME_TICKS - 1) / AUDIO_FRAME_TICKS).toInt()
    }
}
