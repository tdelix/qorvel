package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.player.Delivered
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress

/**
 * What a panel sees of the connections of the engine: none left open beside the stream, nor after it. Over the app's client, whose pool
 * keeps the connections it is done with for minutes, as the app's does.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class StreamConnectionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val streams = MockWebServer().apply {
        dispatcher = TestStreams.dispatcher()
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val streamConnections = WatchedConnections(streams.port)

    /** The panel sends each stream on to the server of the streams, as the port 80 of a provider does. */
    private val panel = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                MockResponse(code = 302, headers = headersOf("Location", streamConnections.url(request.url.encodedPath)), body = "moved")
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val panelConnections = WatchedConnections(panel.port)
    private val gate = StreamGate()
    private val engine = Media3PlaybackEngine(context, okHttp, "QorveL-test/0", gate = gate, playerFactory = { realPace.create(it) })

    @After
    fun tearDown() {
        engine.release()
        realPace.close()
        panelConnections.close()
        streamConnections.close()
        panel.close()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    /** The connection of the redirect stays open in the pool otherwise, which the panel may count as a second stream. */
    @Test
    fun aStreamRedirectedToAnotherServerLeavesNoConnectionToThePanel() {
        engine.prepare(PlaybackItem(panelConnections.url(TestStreams.ts.first().path)))
        engine.play()
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value == PlaybackState.Playing }
        assertTrue("the panel was asked", panelConnections.openedSoFar() >= 1)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panelConnections.openNow() == 0 }
        waitFor(SETTLING_MS)
        assertEquals("connections to the panel while the stream plays", 0, panelConnections.openNow())
        assertTrue("the stream was fetched", streamConnections.openedSoFar() >= 1)
        assertTrue("streams open at once", streamConnections.most() <= 1)
    }

    /** A logo of that server would otherwise leave its connection beside the stream. */
    @Test
    fun theServerAStreamIsRedirectedToIsOneOfTheStream() {
        engine.prepare(PlaybackItem(panelConnections.url(TestStreams.ts.first().path).replace("127.0.0.1", "localhost")))
        engine.play()
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value == PlaybackState.Playing }
        assertTrue("the panel", gate.pacer.isStreaming("localhost"))
        assertTrue("the server it sent the stream to", gate.pacer.isStreaming("127.0.0.1"))
    }

    /** The segments of a playlist end, and their connection would wait in the pool for the next one. */
    @Test
    fun aStoppedStreamLeavesNoConnection() {
        engine.prepare(PlaybackItem(streamConnections.url(TestStreams.hls.first().path)))
        engine.play()
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value == PlaybackState.Playing }
        engine.stop()
        waitFor(SETTLING_MS)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { streamConnections.openNow() == 0 }
        assertEquals(0, streamConnections.openNow())
    }

    @Test
    fun aStreamOpensNoConnectionWhileOneOfThePlayBeforeIsOpen() {
        val before = gate.ticket()
        gate.enter(before)
        engine.prepare(PlaybackItem(streamConnections.url(TestStreams.ts.first().path)))
        engine.play()
        waitFor(SETTLING_MS)
        assertEquals("beside another stream", 0, streamConnections.openedSoFar())
        gate.leave(before)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value == PlaybackState.Playing }
        assertTrue("fetched once its turn came", streamConnections.openedSoFar() >= 1)
        assertTrue("streams open at once", streamConnections.most() <= 1)
    }

    @Test
    fun whatTheStreamGivesIsCountedFromEachItem() {
        engine.prepare(PlaybackItem(streamConnections.url(TestStreams.ts.first().path)))
        engine.play()
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.delivered().frames > 0 }
        val given = engine.delivered()
        assertTrue("bytes of the stream: $given", given.bytes > 0)
        // As fast as the machine allows: pictures go on coming, however busy it is.
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.delivered().frames > given.frames }

        // The pictures the item before shows until the player takes the next are not counted for it.
        engine.prepare(PlaybackItem(streamConnections.url(TestStreams.ts.last().path)))
        assertEquals(Delivered.NOTHING, engine.delivered())
    }

    private fun waitFor(ms: Long) {
        val until = System.nanoTime() + ms * 1_000_000
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { System.nanoTime() >= until }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L

        /** Longer than a connection given back takes to be closed. */
        const val SETTLING_MS = 500L
    }
}
