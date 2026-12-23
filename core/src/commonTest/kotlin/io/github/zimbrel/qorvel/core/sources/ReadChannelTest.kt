package io.github.zimbrel.qorvel.core.sources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadChannelTest {

    // No stream or list address may reach a log: a logged channel names itself without them.
    @Test
    fun toStringKeepsTheIdentityAndLeavesOutAddressesAndHeaderValues() {
        val channel = ReadChannel(
            key = "fictive.one",
            name = "Fictive One",
            number = 7,
            groupKey = "News",
            logoUrl = "http://logo.example.invalid/one.png",
            tvgId = "fictive.one",
            catchup = Catchup(mode = CatchupMode.DEFAULT, days = 3, source = "http://example.invalid/fictive-user/fictive-secret/{utc}"),
            headers = mapOf("http-user-agent" to "FictiveAgent/1.0"),
            stream = StreamRef.Address("http://example.invalid/live/fictive-user/fictive-secret/1.ts"),
        )

        val text = channel.toString()

        listOf("fictive-secret", "example.invalid", "FictiveAgent").forEach {
            assertFalse(text.contains(it), "toString leaks $it: $text")
        }
        assertTrue(text.contains("Fictive One") && text.contains("fictive.one") && text.contains("number=7"), "identity lost: $text")
        assertTrue(text.contains("http-user-agent"), "header names lost: $text")
    }

    @Test
    fun catchupModeIsReadWithoutRegardToCase() {
        assertEquals(CatchupMode.FLUSSONIC, CatchupMode.parse("Flussonic"))
        assertEquals(CatchupMode.DEFAULT, CatchupMode.parse(" default "))
        assertEquals(CatchupMode.APPEND, CatchupMode.parse("APPEND"))
        assertEquals(CatchupMode.SHIFT, CatchupMode.parse("shift"))
    }

    // A format is only supported once checked against a real source: xc is not yet.
    @Test
    fun anUnknownCatchupModeIsNoMode() {
        listOf("xc", "", "  ", null).forEach { assertNull(CatchupMode.parse(it), "mode read from $it") }
    }
}
