package io.github.zimbrel.qorvel.tv.playback

import io.github.zimbrel.qorvel.core.sources.m3u.M3uParser
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.serveStreams

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.TsExtractor
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Shape of the generated test streams, read by Media3's own TS extractor and HLS parser
 * through the local server: no decoder here, the API 24 emulator decodes them in
 * LocalStreamPlaybackInstrumentedTest.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class TestStreamsTest {

    private val server = MockWebServer()
    private val http = OkHttpClient()

    @Before
    fun setUp() {
        server.dispatcher = TestStreams.dispatcher()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    @Test
    fun catalogueOffersTwoTsAndTwoHlsStreamsWithDistinctNames() {
        assertTrue("TS streams: ${TestStreams.ts.size}", TestStreams.ts.size >= 2)
        assertTrue("HLS streams: ${TestStreams.hls.size}", TestStreams.hls.size >= 2)
        val names = TestStreams.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertTrue(TestStreams.ts.all { it.kind == TestStream.Kind.TS })
        assertTrue(TestStreams.hls.all { it.kind == TestStream.Kind.HLS })
    }

    @Test
    fun eachTsStreamHasA64x64AvcTrackAndTwoAacTracksInFrenchAndEnglish() {
        TestStreams.ts.nonEmpty().forEach { stream -> assertTsShape(stream.name, get(stream.path), video = true, languages = FR_EN) }
    }

    @Test
    fun eachHlsStreamOffersOneVideoVariantAndOneAudioRenditionPerLanguage() {
        TestStreams.hls.nonEmpty().forEach { stream ->
            val playlist = parseMultivariant(stream.path)
            assertEquals("${stream.name}: variants", 1, playlist.variants.size)
            assertEquals("${stream.name}: audio group", setOf(playlist.variants.single().audioGroupId), playlist.audios.map { it.groupId }.toSet())
            assertEquals("${stream.name}: audio renditions", FR_EN, playlist.audios.map { it.format.language })
            assertEquals("${stream.name}: rendition names", 2, playlist.audios.map { it.name }.toSet().size)
            assertTrue("${stream.name}: no audio rendition is the default", playlist.audios.first().format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0)
        }
    }

    @Test
    fun eachHlsRenditionIsAnEndedMediaPlaylistOfTsSegments() {
        TestStreams.hls.nonEmpty().forEach { stream ->
            val multivariant = parseMultivariant(stream.path)
            val video = resolve(stream.path, multivariant.variants.single().url.toString())
            assertSegments("${stream.name}/video", video) { label, bytes -> assertTsShape(label, bytes, video = true, languages = emptyList()) }
            multivariant.audios.forEach { audio ->
                val language = audio.format.language!!
                assertSegments("${stream.name}/$language", resolve(stream.path, audio.url.toString())) { label, bytes ->
                    assertTsShape(label, bytes, video = false, languages = listOf(language))
                }
            }
        }
    }

    /** Long enough for the bench to watch one for minutes, their segments as short as those of any other. */
    @Test
    fun theLongStreamsPlayForMinutes() {
        assertTrue("neither in the catalogue", TestStreams.all.none { it == TestStreams.longHls || it == TestStreams.longTs })
        val video = parsePlaylist(resolve(TestStreams.longHls.path, parseMultivariant(TestStreams.longHls.path).variants.single().url.toString()))
        assertTrue("no #EXT-X-ENDLIST", video.hasEndTag)
        assertEquals(TestStreams.LONG_SECONDS * 1_000_000L, video.durationUs)
        assertEquals(TestStreams.HLS_SEGMENT_SECONDS * 1_000_000L, video.targetDurationUs)
        val segments = video.segments.map { get(resolve("${TestStreams.longHls.path.substringBeforeLast('/')}/video/index.m3u8", it.url)) }
        listOf(segments.first(), segments.last()).forEach { assertTsShape("hls-long", it, video = true, languages = FR_EN.take(1)) }
        val ts = get(TestStreams.longTs.path)
        assertTsShape("ts-long", ts, video = true, languages = FR_EN.take(1))
        assertEquals("its last picture", TestStreams.LONG_SECONDS.toLong(), lastPictureUs(ts) / 1_000_000 + 1)
    }

    @Test
    fun theLastingStreamPlaysForAMinute() {
        assertTrue("not in the catalogue", TestStreams.lastingTs !in TestStreams.all)
        val ts = get(TestStreams.lastingTs.path)
        assertTsShape("ts-lasting", ts, video = true, languages = FR_EN.take(1))
        assertEquals("its last picture", TestStreams.LASTING_SECONDS.toLong(), lastPictureUs(ts) / 1_000_000 + 1)
    }

    /** What plays comes at the pace asked for, the playlists at once. */
    @Test
    fun aPacedStreamComesLittleByLittle() {
        server.dispatcher = TestStreams.pacedDispatcher(speed = 4.0)
        fun msFor(path: String) = System.nanoTime().let { start -> get(path); (System.nanoTime() - start) / 1_000_000 }
        val whole = TestStreams.TS_SECONDS * 1_000L / 4
        assertTrue("the playlist waits", msFor(TestStreams.hlsMuxed.path) < whole / 2)
        val took = msFor(TestStreams.ts.first().path)
        assertTrue("$took ms", took in whole * 8 / 10..whole * 5)
    }

    @Test
    fun unknownPathIsNotFoundAndPlaylistsOnlyReferenceServedPaths() {
        assertEquals(404, status("/streams/none.ts"))
        TestStreams.hls.nonEmpty().forEach { stream ->
            mediaPlaylists(stream.path).forEach { path ->
                parsePlaylist(path).segments.forEach { segment -> assertEquals(200, status(resolve(path, segment.url))) }
            }
        }
    }

    @Test
    fun eachStreamWeighsLessThan500KB() {
        TestStreams.all.nonEmpty().forEach { stream ->
            val bytes = when (stream.kind) {
                TestStream.Kind.TS, TestStream.Kind.MKV -> get(stream.path).size
                TestStream.Kind.HLS -> get(stream.path).size +
                    mediaPlaylists(stream.path).sumOf { path ->
                        get(path).size + parsePlaylist(path).segments.sumOf { get(resolve(path, it.url)).size }
                    }
            }
            assertTrue("${stream.name}: $bytes bytes", bytes < 500_000)
        }
    }

    private fun <T> List<T>.nonEmpty(): List<T> = also { assertTrue("empty catalogue", it.isNotEmpty()) }

    /** A 64×64 AVC track starting on a key frame if [video], and one AAC track per [languages], all with samples. */
    private fun assertTsShape(label: String, bytes: ByteArray, video: Boolean, languages: List<String>) {
        val output = CapturingOutput()
        extract(TsExtractor(), bytes, output)
        val videoTracks = output.tracks.values.filter { it.format?.sampleMimeType == MimeTypes.VIDEO_H264 }
        val audio = output.tracks.values.filter { it.format?.sampleMimeType == MimeTypes.AUDIO_AAC }
        assertEquals("$label: video tracks", if (video) 1 else 0, videoTracks.size)
        assertEquals("$label: audio languages", languages, audio.map { it.format!!.language })
        assertEquals("$label: other tracks", videoTracks.size + audio.size, output.tracks.size)
        if (video) {
            assertEquals("$label: width", 64, videoTracks.single().format!!.width)
            assertEquals("$label: height", 64, videoTracks.single().format!!.height)
            val firstVideoFlags = videoTracks.single().sampleFlags.firstOrNull()
            assertNotNull("$label: no video sample", firstVideoFlags)
            assertTrue("$label: first video sample is not a key frame", firstVideoFlags!! and C.BUFFER_FLAG_KEY_FRAME != 0)
        }
        assertTrue("$label: no audio sample", audio.all { it.sampleFlags.isNotEmpty() })
    }

    /** When the last picture of [bytes] is shown, from the first one. */
    private fun lastPictureUs(bytes: ByteArray): Long {
        val output = CapturingOutput()
        extract(TsExtractor(), bytes, output)
        val times = output.tracks.values.single { it.format?.sampleMimeType == MimeTypes.VIDEO_H264 }.sampleTimes
        return times.max() - times.min()
    }

    /** [path] is an ended VOD media playlist of 2 segments or more, 2 to 10 s long, each segment checked by [check]. */
    private fun assertSegments(label: String, path: String, check: (String, ByteArray) -> Unit) {
        val playlist = parsePlaylist(path)
        assertTrue("$label: no #EXT-X-ENDLIST", playlist.hasEndTag)
        assertTrue("$label: ${playlist.segments.size} segment(s)", playlist.segments.size >= 2)
        val seconds = playlist.durationUs / 1_000_000.0
        assertTrue("$label: lasts $seconds s", seconds in 2.0..10.0)
        playlist.segments.forEach { segment -> check("$label/${segment.url}", get(resolve(path, segment.url))) }
    }

    /** The served paths of every media playlist of the HLS stream at [path]: its video variants and audio renditions. */
    private fun mediaPlaylists(path: String): List<String> {
        val multivariant = parseMultivariant(path)
        return (multivariant.variants.map { it.url } + multivariant.audios.map { it.url }).map { resolve(path, it.toString()) }
    }

    private fun extract(extractor: Extractor, bytes: ByteArray, output: ExtractorOutput) {
        val source = ByteArrayDataSource(bytes)
        source.open(DataSpec(Uri.EMPTY))
        // Unknown length: the extractor reads straight through instead of seeking for the duration.
        val input = DefaultExtractorInput(source, 0, C.LENGTH_UNSET.toLong())
        extractor.init(output)
        val position = PositionHolder()
        while (true) {
            when (extractor.read(input, position)) {
                Extractor.RESULT_END_OF_INPUT -> break
                Extractor.RESULT_SEEK -> error("unexpected seek to ${position.position}")
            }
        }
        source.close()
    }

    private fun parsePlaylist(path: String): HlsMediaPlaylist =
        HlsPlaylistParser().parse(Uri.parse(server.url(path).toString()), get(path).inputStream()) as HlsMediaPlaylist

    private fun parseMultivariant(path: String): HlsMultivariantPlaylist =
        HlsPlaylistParser().parse(Uri.parse(server.url(path).toString()), get(path).inputStream()) as HlsMultivariantPlaylist

    private fun resolve(playlistPath: String, url: String): String =
        server.url(playlistPath).resolve(url)!!.encodedPath

    /** What an app outside the tests is given: each address leads to a stream on the host it was asked from. */
    @Test
    fun theListOfTheLocalServerLeadsToItsStreams() = serveStreams(port = 0).use { local ->
        fun body(url: String) = http.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body.string() }
        val (code, list) = body("http://127.0.0.1:${local.port}/list.m3u")
        assertEquals(200, code)
        val channels = M3uParser.parse(list).channels
        assertEquals(listOf("Blue channel", "Red channel"), channels.map { it.name })
        assertEquals(listOf(200, 200), channels.map { body(it.streamUrl).first })
        assertTrue(channels.all { it.streamUrl.startsWith("http://127.0.0.1:${local.port}/") })
    }

    private fun get(path: String): ByteArray =
        http.newCall(Request.Builder().url(server.url(path)).build()).execute().use { response ->
            assertEquals("GET $path", 200, response.code)
            response.body.bytes()
        }

    private fun status(path: String): Int =
        http.newCall(Request.Builder().url(server.url(path)).build()).execute().use { it.code }

    private class CapturingTrack : TrackOutput {
        var format: Format? = null
        val sampleFlags = mutableListOf<Int>()
        val sampleTimes = mutableListOf<Long>()
        private val sink = ByteArray(4096)

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val read = input.read(sink, 0, minOf(length, sink.size))
            return if (read == C.RESULT_END_OF_INPUT && !allowEndOfInput) error("unexpected end of input") else read
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            data.skipBytes(length)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            sampleFlags += flags
            sampleTimes += timeUs
        }
    }

    private class CapturingOutput : ExtractorOutput {
        val tracks = linkedMapOf<Int, CapturingTrack>()
        override fun track(id: Int, type: Int): TrackOutput = tracks.getOrPut(id) { CapturingTrack() }
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) = Unit
    }

    private companion object {
        val FR_EN = listOf("fr", "en")
    }
}
