package io.github.zimbrel.qorvel.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PlaybackItemTest {

    @Test
    fun toStringShowsNeitherTheAddressNorAHeaderValue() {
        // Xtream and Stalker addresses carry the account in the path: never in a log or a failure message.
        val item = PlaybackItem("http://example.invalid/live/user123/pass456/1.ts", mapOf("Referer" to "http://ref.invalid/secret789"))

        val text = item.toString()

        listOf("example.invalid", "user123", "pass456", "ref.invalid", "secret789").forEach {
            assertFalse("$it in $text", text.contains(it))
        }
    }

    @Test
    fun itemsWithTheSameAddressAndHeadersAreEqual() {
        val a = PlaybackItem("http://127.0.0.1/a.ts", mapOf("User-Agent" to "x"))
        val b = PlaybackItem("http://127.0.0.1/a.ts", mapOf("User-Agent" to "x"))

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }
}
