package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** A part left before its end costs its provider nothing more, and its connection is closed before the next one opens, to the instant. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class CutOffDataSourceTest {
    private val sockets = WatchedSockets()
    private val okHttp = OkHttpClient.Builder().socketFactory(sockets).build()
    private val realPace = RealPacePlayers()
    private val asked = AtomicInteger()

    /** Whether the server takes its time to answer from now on. */
    @Volatile
    private var isSilent = false

    /** Slower than what is asked for, and never silent: there is always a little more to read. */
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked.incrementAndGet()
                val path = request.url.encodedPath
                val answer = when {
                    path == "/file" -> MockResponse.Builder().body(endless())
                    path == "/chunked" -> MockResponse.Builder().chunkedBody(endless(), maxChunkSize = 4_096)
                    path == "/short" -> return MockResponse(body = "whole")
                    path == TestStreams.longTs.path -> TestStreams.inParts(path, request.headers["Range"]).newBuilder()
                    else -> return TestStreams.dispatcher().dispatch(request)
                }
                if (isSilent) answer.headersDelay(SILENCE_MS, TimeUnit.MILLISECONDS)
                return answer.throttleBody(BYTES_PER_PERIOD, PERIOD_MS, TimeUnit.MILLISECONDS).build()
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val engine = lazy {
        Media3PlaybackEngine(ApplicationProvider.getApplicationContext(), okHttp, "QorveL-test/0", playerFactory = { realPace.create(it) })
    }

    @After
    fun tearDown() {
        if (engine.isInitialized()) engine.value.release()
        realPace.close()
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun endless() = Buffer().write(ByteArray(20_000_000))

    private fun url(path: String) = "http://127.0.0.1:${server.port}$path"

    private fun source(from: OkHttpClient = okHttp): DataSource {
        val client = from.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()
        return CutOffDataSource(client) { OkHttpDataSource.Factory(it).createDataSource() }
    }

    private fun assertCutAtOnce(path: String) {
        val source = source()
        source.open(DataSpec(url(path).toUri()))
        source.read(ByteArray(1_000), 0, 1_000)
        assertEquals(1, sockets.openNow())
        val received = sockets.received()
        source.close()
        assertEquals("closed when the source is", 0, sockets.openNow())
        assertEquals("bytes read of what nobody wants any more", received, sockets.received())
    }

    @Test
    fun aFileLeftBeforeItsEndIsReadNoFurther() = assertCutAtOnce("/file")

    @Test
    fun aFileOfUntoldLengthLeftBeforeItsEndIsReadNoFurther() = assertCutAtOnce("/chunked")

    /** The same source is opened again for a part further on. */
    @Test
    fun aSourceClosedOpensAgain() {
        val source = source()
        repeat(2) {
            source.open(DataSpec(url("/file").toUri()))
            source.close()
        }
        source.open(DataSpec(url("/short").toUri()))
        val whole = ByteArray(10)
        assertEquals("whole", String(whole, 0, source.read(whole, 0, whole.size)))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(whole, 0, whole.size))
        source.close()
        source.close()
        assertEquals(3, sockets.openedSoFar())
        assertEquals("one at a time", 1, sockets.most())
        assertEquals(0, sockets.openNow())
    }

    /** There, cancelling leaves the connection open: it is closed with the body. */
    @Test
    fun aFileLeftOverHttp2ClosesItsConnectionToo() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val spoken = CopyOnWriteArrayList<Protocol>()
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = okHttp.newBuilder().sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
            .addNetworkInterceptor { chain -> chain.proceed(chain.request()).also { spoken += it.protocol } }.build()
        MockWebServer().use { secure ->
            secure.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory())
            secure.dispatcher = server.dispatcher
            secure.start(InetAddress.getLoopbackAddress(), 0)
            val source = source(client)
            repeat(3) {
                source.open(DataSpec("https://127.0.0.1:${secure.port}/file".toUri()))
                source.read(ByteArray(1_000), 0, 1_000)
                assertEquals(1, sockets.openNow())
                source.close()
                assertEquals("closed when the source is", 0, sockets.openNow())
            }
        }
        assertEquals(List(3) { Protocol.HTTP_2 }, spoken)
        assertEquals("one at a time", 1, sockets.most())
    }

    /** What the tests below rest on. */
    @Test
    fun aConnectionBesideAnotherIsCounted() {
        val sources = List(2) { source().also { it.open(DataSpec(url("/file").toUri())) } }
        sources.forEach(DataSource::close)
        assertEquals(2, sockets.most())
        assertEquals(0, sockets.openNow())
    }

    private fun play(item: PlaybackItem) {
        engine.value.prepare(item)
        engine.value.play()
        await { engine.value.state.value == PlaybackState.Playing && engine.value.positionMs > item.startMs }
    }

    private fun await(done: () -> Boolean) = RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { done() }

    private fun assertOneAtATime(opened: Int) {
        assertTrue("opened: ${sockets.openedSoFar()}", sockets.openedSoFar() >= opened)
        assertEquals("open at once, to the instant", 1, sockets.most())
    }

    @Test
    fun aMovieOpenedAndMovedInHasOneConnectionAtATime() {
        play(PlaybackItem(url(TestStreams.longTs.path), isRecording = true, isMovable = true))
        await { engine.value.isSeekable == true }
        for (to in listOf(200_000L, 50_000L, 300_000L)) {
            engine.value.seekTo(to)
            await { engine.value.state.value == PlaybackState.Playing && engine.value.positionMs > to }
        }
        assertOneAtATime(opened = 5)
    }

    /** The request is given up while nothing came of it yet: its connection is closed all the same before the next one opens. */
    @Test
    fun aMoveBeforeTheServerAnsweredTheOneBeforeHasOneConnectionAtATime() {
        play(PlaybackItem(url(TestStreams.longTs.path), isRecording = true, isMovable = true))
        await { engine.value.isSeekable == true }
        isSilent = true
        for (to in listOf(200_000L, 100_000L, 300_000L)) {
            val before = asked.get()
            engine.value.seekTo(to)
            await { asked.get() > before }
        }
        isSilent = false
        engine.value.seekTo(50_000)
        await { engine.value.state.value == PlaybackState.Playing && engine.value.positionMs in 50_001..99_999 }
        assertOneAtATime(opened = 5)
        engine.value.stop()
        await { sockets.openNow() == 0 }
    }

    /** A replay, whose length is known, and a channel after it, left midway each time. */
    @Test
    fun aReplayAndAChannelLeftMidwayHaveOneConnectionAtATime() {
        repeat(2) {
            play(PlaybackItem(url(TestStreams.longTs.path), isRecording = true))
            play(PlaybackItem(url(TestStreams.longTs.path)))
        }
        assertOneAtATime(opened = 4)
    }

    /** The segments of a playlist, each read to its end, for a channel as for a replay. */
    @Test
    fun aPlaylistHasOneConnectionAtATime() {
        play(PlaybackItem(url(TestStreams.hlsMuxed.path)))
        play(PlaybackItem(url(TestStreams.hlsMuxed.path), isRecording = true))
        engine.value.stop()
        await { sockets.openNow() == 0 }
        assertOneAtATime(opened = 4)
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L

        /** Longer than what the test does meanwhile. */
        const val SILENCE_MS = 2_000L
        const val BYTES_PER_PERIOD = 20_000L
        const val PERIOD_MS = 20L
    }
}
