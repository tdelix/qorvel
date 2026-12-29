package io.github.zimbrel.qorvel.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** The channel's VLC options become the stream's HTTP headers. */
class PlaybackHeadersTest {
    @Test
    fun userAgentAndReferrerBecomeHttpHeaders() {
        assertEquals(
            mapOf("User-Agent" to "Agent/1", "Referer" to "http://r.test/"),
            playbackHeaders(mapOf("http-user-agent" to "Agent/1", "http-referrer" to "http://r.test/")),
        )
    }

    @Test
    fun theVlcPrefixAndTheCaseAreIgnored() {
        assertEquals(
            mapOf("User-Agent" to "Agent/1", "Referer" to "http://r.test/"),
            playbackHeaders(mapOf("vlc:HTTP-User-Agent" to "Agent/1", "VLC:http-referrer" to "http://r.test/")),
        )
    }

    @Test
    fun otherKeysAndBlankValuesAreLeftOut() {
        assertEquals(
            emptyMap<String, String>(),
            playbackHeaders(mapOf("http-user-agent" to " ", "tvg-id" to "x", "http-reconnect" to "true", "catchup" to "default")),
        )
    }

    @Test
    fun aValueNoHttpHeaderMayCarryIsLeftOut() {
        // OkHttp refuses it with an exception that quotes the value, which may be a token.
        assertEquals(
            mapOf("Referer" to "http://r.test/"),
            playbackHeaders(mapOf("http-user-agent" to "Agent\u00e9/1", "http-referrer" to "http://r.test/")),
        )
        assertEquals(emptyMap<String, String>(), playbackHeaders(mapOf("http-referrer" to "a\u0001b")))
    }
}
