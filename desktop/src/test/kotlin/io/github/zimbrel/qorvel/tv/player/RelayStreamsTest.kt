package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.teststreams.TestStreams
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient

/** The streams of the PC as an engine reads them, from a channel that goes on. */
class RelayStreamsTest {
    private val server = MockWebServer().apply {
        dispatcher = TestStreams.pacedDispatcher(1.0)
        start(InetAddress.getByName("127.0.0.1"), 0)
    }
    private val sockets = KeptSockets()
    private val streams = RelayStreams(OkHttpClient.Builder().socketFactory(sockets).build(), "QorveL-test/0", StreamGate())
    private val received = AtomicLong()

    @AfterTest
    fun stop() {
        streams.close()
        server.close()
    }

    private fun begin() {
        val address = streams.serve(PlaybackItem("http://127.0.0.1:${server.port}${TestStreams.lastingTs.path}"), received) {}
        assertTrue(URI(assertNotNull(address)).toURL().openStream().read() >= 0)
        assertEquals(1, sockets.open)
    }

    @Test
    fun leftTheStreamIsClosedBeforeItReturnsThoughTheEngineStillReads() {
        begin()
        streams.leave()
        assertEquals(0, sockets.open)
        // And another opens after it.
        begin()
        assertEquals("QorveL-test/0", server.takeRequest().headers["User-Agent"])
    }

    @Test
    fun closedSoIsTheStream() {
        begin()
        streams.close()
        assertEquals(0, sockets.open)
    }
}
