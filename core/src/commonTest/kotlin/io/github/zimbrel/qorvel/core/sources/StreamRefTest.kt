package io.github.zimbrel.qorvel.core.sources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class StreamRefTest {

    @Test
    fun providerIdKeepsAPlainIdentifier() {
        assertEquals("1234", StreamRef.ProviderId("1234").id)
    }

    // Xtream and Stalker store the identifier only: an address or a credential path is refused.
    @Test
    fun providerIdRefusesAnAddressAPathOrABlankValue() {
        listOf("http://example.invalid/live/u/p/1.ts", "u/p/1", "1?token=x", "user@host", "", " ").forEach {
            assertFailsWith<IllegalArgumentException>("accepted '$it'") { StreamRef.ProviderId(it) }
        }
    }

    @Test
    fun addressToStringLeavesOutTheAddress() {
        val text = StreamRef.Address("http://example.invalid/live/fictive-user/fictive-secret/1.ts").toString()

        assertFalse(text.contains("example.invalid") || text.contains("fictive-secret"), "toString leaks: $text")
    }
}
