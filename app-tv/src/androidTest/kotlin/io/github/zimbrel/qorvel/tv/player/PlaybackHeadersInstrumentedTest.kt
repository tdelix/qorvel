package io.github.zimbrel.qorvel.tv.player

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The channel's `http-user-agent` and `http-referrer` reach the server, on API 24. */
@RunWith(AndroidJUnit4::class)
class PlaybackHeadersInstrumentedTest {
    private val harness = DeviceMedia3Harness()
    private val engine = harness.onEngine { harness.newEngine() }

    @After
    fun tearDown() {
        harness.onEngine { engine.release() }
        harness.close()
    }

    @Test
    fun theChannelUserAgentAndRefererReachTheServer() {
        val headers = playbackHeaders(mapOf("http-user-agent" to "ChannelAgent/1.0", "http-referrer" to "http://referer.test/"))
        val item = PlaybackItem(harness.playable.url, headers)
        harness.onEngine {
            engine.setSurface(harness.surface())
            engine.prepare(item)
            engine.play()
        }
        harness.awaitUntil("stream requested") { harness.streams.requests.isNotEmpty() }
        val request = harness.streams.requests.first()
        assertEquals(listOf("ChannelAgent/1.0"), request.headers.values("User-Agent"))
        assertEquals(listOf("http://referer.test/"), request.headers.values("Referer"))
    }
}
