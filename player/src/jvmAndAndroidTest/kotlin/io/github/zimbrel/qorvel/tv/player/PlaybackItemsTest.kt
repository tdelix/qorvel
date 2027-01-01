package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.core.catchup.ReplayAddress
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The item of a stored channel is composed when it is played, never kept. */
class PlaybackItemsTest {
    private class ComposingReader : SourceReader {
        var calls = 0
        override suspend fun categories(secrets: SourceSecrets): List<ReadCategory> = emptyList()
        override fun channels(secrets: SourceSecrets): Flow<ReadChannel> = emptyFlow()
        override suspend fun playbackUrl(stream: StreamRef, secrets: SourceSecrets): String {
            calls++
            return "http://provider.test/live/$SECRET/${(stream as StreamRef.ProviderId).id}.ts?n=$calls"
        }

        override suspend fun replayUrl(channel: ReadChannel, slot: ReplaySlot, secrets: SourceSecrets): ReplayAddress? = null
    }

    private val secrets = SourceSecrets.Xtream(username = "u", password = "p")

    @Test
    fun eachPlayComposesTheAddressAgainAndConvertsTheHeaders() = runTest {
        val reader = ComposingReader()
        val stream = StreamRef.ProviderId("42")
        val headers = mapOf("http-user-agent" to "Agent/1")

        val first = playbackItem(reader, stream, headers, secrets)
        val second = playbackItem(reader, stream, headers, secrets)

        assertEquals(2, reader.calls)
        assertEquals("http://provider.test/live/$SECRET/42.ts?n=1", first.url)
        assertEquals("http://provider.test/live/$SECRET/42.ts?n=2", second.url)
        assertEquals(mapOf("User-Agent" to "Agent/1"), first.headers)
        assertFalse(SECRET in first.toString())
        assertFalse("Agent/1" in first.toString())
    }

    private companion object {
        const val SECRET = "markersecret4e1f"
    }
}
