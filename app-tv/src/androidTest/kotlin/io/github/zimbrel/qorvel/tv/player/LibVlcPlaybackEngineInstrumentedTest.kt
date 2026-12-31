package io.github.zimbrel.qorvel.tv.player

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.ImageReader
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.teststreams.CountedAnswers
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcSubtitles
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What only libVLC's own code can prove: that it is let go of, reads through the relay alone, and draws its subtitles apart. */
@RunWith(AndroidJUnit4::class)
class LibVlcPlaybackEngineInstrumentedTest {
    private val harness = DeviceLibVlcHarness()
    private val engine = harness.onEngine { harness.newEngine() }
    private var released = false

    @After
    fun tearDown() {
        if (!released) release()
        harness.close()
    }

    private fun release() {
        released = true
        harness.onEngine { engine.release() }
    }

    private fun play(item: PlaybackItem) {
        harness.onEngine {
            engine.prepare(item)
            engine.play()
        }
        try {
            harness.awaitUntil("a picture") { engine.state.value == PlaybackState.Playing && engine.videoSize.value != null }
        } catch (e: AssertionError) {
            throw AssertionError("${engine.state.value}, picture of ${engine.videoSize.value}, tracks ${engine.tracks.value}", e)
        }
    }

    /**
     * libVLC reads its layout listener twice on the main thread, and the release took it away from another one in between: a null
     * object on the main thread, the app ended. Each round is released at another moment from the start of the stream, 0 to 190 ms, where
     * the size of the picture is told. It proves little: the window is a few instructions wide, and the run without the remedy
     * (`emu-vlcred`) passed all the same. The order that closes it is proved by `LibVlcPlaybackEngineTest`; this one only shows that
     * releasing at any moment of the opening ends nothing.
     */
    @Test
    fun releasingAtAnyMomentOfTheOpeningNeverEndsTheApp() {
        repeat(ROUNDS) { round ->
            val another = harness.onEngine { harness.newEngine() }
            harness.onEngine {
                another.setSurface(harness.surface())
                another.prepare(harness.playable)
                another.play()
            }
            SystemClock.sleep((round % 20) * 10L)
            harness.onEngine { another.release() }
        }
    }

    private fun item(stream: TestStream) = PlaybackItem(harness.streams.url(stream.path))

    private fun usedKb(): Int {
        Runtime.getRuntime().gc()
        SystemClock.sleep(SETTLE_MS)
        return Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
    }

    /** The first change has loaded what each kind of stream needs, which stays loaded. */
    @Test
    fun twentyChangesTakeNoMoreMemoryThanTheFirst() {
        harness.onEngine { engine.setSurface(harness.surface()) }
        val items = listOf(harness.playable, harness.otherPlayable)
        items.forEach(::play)
        val first = usedKb()
        for (change in 2..CHANGES) play(items[change % 2])
        val last = usedKb()
        Log.i("QorvelBench", "libVLC memory after 1 change: $first KB, after $CHANGES: $last KB")
        assertTrue("$first KB after the first change, $last after $CHANGES", last < first * MOST_GROWTH)
    }

    @Test
    fun theSurfaceIsGivenBackOnceReleased() {
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        harness.onEngine { engine.setSurface(surface) }
        play(harness.playable)
        release()
        // Android refuses a second producer as long as the first is there.
        val deadline = SystemClock.elapsedRealtime() + DeviceMedia3Harness.TIMEOUT_MS
        while (true) {
            val canvas = runCatching { surface.lockCanvas(null) }.getOrNull()
            if (canvas != null) {
                surface.unlockCanvasAndPost(canvas)
                break
            }
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("the surface is still held")
            SystemClock.sleep(DeviceMedia3Harness.POLL_MS)
        }
        val threads = { Thread.getAllStackTraces().keys.map { it.name }.filter { it.startsWith("vlc-") } }
        harness.awaitUntil("the threads of the engine gone: ${threads()}") { threads().isEmpty() }
        surface.release()
        texture.release()
    }

    /** Has [use] play a stream whose server sends two seconds of it, then nothing: libVLC waits for the network, its sound still to play. */
    private fun withSilentStream(stream: TestStream = TestStreams.ts.first(), use: (WatchedConnections) -> Unit) = MockWebServer().use { server ->
        server.dispatcher = TestStreams.stallingDispatcher(stream, TestStreams.Stall.SILENT, everyTime = true)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        WatchedConnections(server.port).use { connections ->
            harness.onEngine { engine.setSurface(harness.surface()) }
            play(PlaybackItem(connections.url(stream.path)))
            use(connections)
        }
    }

    private fun assertStopsAtOnce() {
        val closed = CountDownLatch(1)
        val from = SystemClock.elapsedRealtime()
        harness.onEngine {
            engine.stop()
            (engine as FreesSurfaceLater).whenSurfaceFree(closed::countDown)
        }
        assertTrue("never closed", closed.await(DeviceMedia3Harness.TIMEOUT_MS, TimeUnit.MILLISECONDS))
        val tookMs = SystemClock.elapsedRealtime() - from
        Log.i("QorvelBench", "libVLC stopped in $tookMs ms")
        assertTrue("libVLC took $tookMs ms to stop", tookMs < QUICK_MS)
    }

    @Test
    fun aStreamThatWaitsForItsServerIsStoppedAtOnce() = withSilentStream { connections ->
        assertStopsAtOnce()
        assertEquals("left at its server", 0, connections.openNow())
    }

    /** One of its segments does not come to its end. */
    @Test
    fun aListThatWaitsForItsServerIsStoppedAtOnce() = withSilentStream(TestStreams.hls.first()) { connections ->
        assertStopsAtOnce()
        assertEquals("left at its server", 0, connections.openNow())
    }

    @Test
    fun aPausedStreamIsStoppedAtOnce() = withSilentStream { connections ->
        harness.onEngine { engine.pause() }
        harness.awaitUntil("Paused") { engine.state.value == PlaybackState.Paused }
        assertStopsAtOnce()
        assertEquals("left at its server", 0, connections.openNow())
    }

    @Test
    fun aMovieMovedInIsStoppedAtOnce() {
        harness.onEngine { engine.setSurface(harness.surface()) }
        play(harness.streams.movie)
        harness.awaitUntil("a movie to move in") { engine.isSeekable == true }
        harness.onEngine { engine.seekTo(MOVED_TO_MS) }
        harness.awaitUntil("there") { engine.state.value == PlaybackState.Playing && engine.positionMs > MOVED_TO_MS }
        assertStopsAtOnce()
    }

    /** As the app does when it goes: neither the sound left to play nor the server holds it. */
    @Test
    fun anEngineReleasedWhileItPlaysIsGoneAtOnce() {
        val threads = { Thread.getAllStackTraces().keys.filter { it.name == "vlc-engine" }.toSet() }
        // Those of the engines that the tests before released may still be there.
        val others = threads()
        withSilentStream { connections ->
            val from = SystemClock.elapsedRealtime()
            release()
            harness.awaitUntil("the thread of the engine gone") { (threads() - others).isEmpty() }
            val tookMs = SystemClock.elapsedRealtime() - from
            assertTrue("libVLC took $tookMs ms to go", tookMs < QUICK_MS)
            assertEquals("left at its server", 0, connections.openNow())
        }
    }

    /** What the screen shows: the colour of the stream, on a surface that comes before it or after. */
    @Test
    fun thePictureIsDrawnOnTheSurfaceEvenOneThatComesLate() {
        ImageReader.newInstance(PICTURE, PICTURE, PixelFormat.RGBX_8888, 3).use { screen ->
            harness.onEngine {
                engine.prepare(harness.otherPlayable)
                engine.play()
            }
            harness.awaitUntil("${engine.state.value}, not playing without a surface") { engine.state.value == PlaybackState.Playing }
            harness.onEngine { engine.setSurface(screen.surface) }
            awaitColour(screen, "blue") { Color.blue(it) > COLOURED && Color.red(it) < COLOURED }
            play(harness.playable)
            awaitColour(screen, "red") { Color.red(it) > COLOURED && Color.blue(it) < COLOURED }
            harness.awaitUntil("pictures counted") { engine.delivered().frames > 0 }
            assertTrue(engine.delivered().bytes > 0)
            harness.onEngine { engine.setSurface(null) }
        }
    }

    private fun awaitColour(screen: ImageReader, what: String, seen: (Int) -> Boolean) {
        var last = 0
        harness.awaitUntil("a $what picture, not ${Integer.toHexString(last)}") {
            // libVLC blackens the surface between two streams, in another format the reader refuses.
            val latest = try { screen.acquireLatestImage() } catch (_: UnsupportedOperationException) { null }
            latest?.use { image ->
                val plane = image.planes.single()
                val at = image.height / 2 * plane.rowStride + image.width / 2 * plane.pixelStride
                last = Color.rgb(plane.buffer.get(at).toInt() and 0xFF, plane.buffer.get(at + 1).toInt() and 0xFF, plane.buffer.get(at + 2).toInt() and 0xFF)
            }
            seen(last)
        }
    }

    @Test
    fun theImagesOfABroadcastComeApartFromThePictureThenGo() = assertSubtitles(item(TestStreams.subtitledByImages))

    @Test
    fun aTextComesApartFromThePictureThenGoes() = assertSubtitles(item(TestStreams.subtitledByText))

    /** The one kind Media3 does not read. */
    @Test
    fun theTeletextOfABroadcastComesApartFromThePictureThenGoes() = assertSubtitles(item(TestStreams.subtitledByTeletext))

    private fun assertSubtitles(item: PlaybackItem) {
        harness.onEngine {
            engine.setSurface(harness.surface())
            engine.setPreferredLanguages(audio = listOf("fr"), subtitles = listOf("fr"))
        }
        play(item)
        harness.awaitUntil("subtitles") { engine.subtitles.value?.top != null }
        val shown = harness.onEngine { engine.subtitles.value as LibVlcSubtitles }
        Log.i("QorvelBench", "libVLC subtitles from ${shown.top} of the picture")
        assertTrue("low in the picture: ${shown.top}", checkNotNull(shown.top) > 0.5f)
        harness.awaitUntil("none after them") { engine.state.value != PlaybackState.Playing || engine.subtitles.value?.top == null }
        assertEquals("while the picture goes on", PlaybackState.Playing, harness.onEngine { engine.state.value })
    }

    @Test
    fun neitherTheAddressOfAStreamNorItsHeadersReachTheLog() {
        val marks = listOf("fake-user", "fake-password", "fake-referer")
        harness.onEngine { engine.setSurface(harness.surface()) }
        play(PlaybackItem("${harness.playable.url}?u=fake-user&p=fake-password", mapOf("Referer" to "http://fake-referer.test/")))
        harness.onEngine {
            engine.prepare(PlaybackItem(harness.streams.url("/live/fake-user/fake-password/1.ts")))
            engine.play()
        }
        harness.awaitUntil("Failed") { engine.state.value == PlaybackState.Failed(PlaybackError.NETWORK, 404) }
        harness.onEngine {
            // Nobody listens there.
            engine.prepare(PlaybackItem("rtsp://fake-user:fake-password@127.0.0.1:1/live"))
            engine.play()
        }
        harness.awaitUntil("Failed") { engine.state.value == PlaybackState.Failed(PlaybackError.NETWORK) }
        val logged = Runtime.getRuntime().exec(arrayOf("logcat", "-d")).inputStream.bufferedReader().readLines()
            // The server of the test logs what it is asked.
            .filterNot { "MockWebServer" in it }
        assertTrue("the log is read", logged.any { "QorvelPlayer" in it })
        marks.forEach { mark -> assertFalse(mark, logged.any { mark in it }) }
        val asked = harness.streams.requests.filter { "fake-user" in it.url.toString() }
        assertTrue(asked.isNotEmpty())
        asked.forEach { assertEquals(listOf(DeviceMedia3Harness.DEFAULT_USER_AGENT), it.headers.values("User-Agent")) }
    }

    /** What a provider sees when the sound comes in a playlist of its own. It tells what is, in the log, and judges nothing of it. */
    @Test
    fun theConnectionsOfASoundOfItsOwnAreTold() {
        val answers = CountedAnswers(SEGMENT_MS)
        MockWebServer().use { server ->
            server.dispatcher = answers
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            WatchedConnections(server.port).use { connections ->
                harness.onEngine {
                    engine.setSurface(harness.surface())
                    engine.setPreferredLanguages(audio = listOf("fr"), subtitles = null)
                }
                play(PlaybackItem(connections.url(TestStreams.hls.first().path)))
                harness.awaitUntil("the last segment of both: ${answers.asked}") {
                    listOf("video", "audio-fra").all { part -> answers.asked.any { it.endsWith("/$part/segment${TestStreams.HLS_SEGMENTS - 1}.ts") } }
                }
                Log.i("QorvelBench", "libVLC, a sound of its own: ${connections.most()} connections at once, together ${answers.atOnce}, asked ${answers.asked}")
                harness.onEngine { engine.stop() }
            }
        }
    }

    /** Why libVLC reads nothing over HTTP on a device that has a proxy: it asks it for the addresses of the device itself. */
    @Test
    fun aProxyIsAskedForTheAddressesOfTheDeviceToo() {
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { proxy ->
            proxy.soTimeout = DeviceMedia3Harness.TIMEOUT_MS.toInt()
            System.setProperty("http.proxyHost", "127.0.0.1")
            System.setProperty("http.proxyPort", "${proxy.localPort}")
            try {
                harness.onEngine {
                    engine.prepare(harness.playable)
                    engine.play()
                }
                val asked = proxy.accept().use { it.getInputStream().bufferedReader().readLine() }
                assertTrue(asked, asked.startsWith("GET http://127.0.0.1:"))
            } finally {
                System.clearProperty("http.proxyHost")
                System.clearProperty("http.proxyPort")
                harness.onEngine { engine.stop() }
            }
        }
    }

    private companion object {
        const val CHANGES = 20
        const val ROUNDS = 300
        const val MOST_GROWTH = 1.10
        const val SETTLE_MS = 500L

        /** Well over what separates two requests to a server. */
        const val SEGMENT_MS = 800L

        /** Less than the sound that is left to play. */
        const val QUICK_MS = 1_000L
        const val MOVED_TO_MS = 1_000L
        const val PICTURE = 64
        const val COLOURED = 120
    }
}
