package io.github.zimbrel.qorvel.core.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChannelTest {

    // No stream or list address may reach a log: a logged Channel names itself without them.
    @Test
    fun toStringLeavesOutTheStreamAddressAndAttributeValues() {
        val channel = Channel(
            name = "Fictive One",
            streamUrl = "http://example.invalid/live/fictive-user/fictive-secret/1.ts",
            tvgId = "fictive.one",
            attributes = mapOf("catchup-source" to "http://example.invalid/timeshift/fictive-user/fictive-secret/{utc}"),
        )

        val text = channel.toString()

        assertFalse(text.contains("fictive-secret"), "toString leaks an address: $text")
        assertFalse(text.contains("example.invalid"), "toString leaks an address: $text")
        assertTrue(text.contains("Fictive One") && text.contains("fictive.one"), "toString lost the channel's identity: $text")
        assertTrue(text.contains("catchup-source"), "toString lost the attribute keys: $text")
    }
}
