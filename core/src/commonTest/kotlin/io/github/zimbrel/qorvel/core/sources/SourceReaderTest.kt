package io.github.zimbrel.qorvel.core.sources

import io.github.zimbrel.qorvel.core.catchup.ReplayAddress
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SourceReaderTest {

    /** An Xtream-like reader over fabricated data: host at construction, credentials on each call. */
    private class FakeXtreamReader(private val host: String) : SourceReader {
        override suspend fun categories(secrets: SourceSecrets): List<ReadCategory> =
            listOf(ReadCategory(key = "10", name = "News", order = 0))

        override fun channels(secrets: SourceSecrets): Flow<ReadChannel> = flowOf(
            ReadChannel(key = "1", name = "Fictive One", number = 1, groupKey = "10", stream = StreamRef.ProviderId("1")),
            ReadChannel(key = "2", name = "Fictive Two", number = 2, groupKey = "10", stream = StreamRef.ProviderId("2")),
        )

        override suspend fun playbackUrl(stream: StreamRef, secrets: SourceSecrets): String {
            val credentials = secrets as SourceSecrets.Xtream
            val id = (stream as StreamRef.ProviderId).id
            return "http://$host/live/${credentials.username}/${credentials.password}/$id.ts"
        }

        override suspend fun replayUrl(channel: ReadChannel, slot: ReplaySlot, secrets: SourceSecrets): ReplayAddress? = null
    }

    private val reader = FakeXtreamReader(host = "xtream.example.invalid")
    private val secrets = SourceSecrets.Xtream(username = "fictive-user", password = "fictive-secret")

    @Test
    fun readChannelsCarryTheProviderIdentifierAndNoCredential() = runTest {
        val channels = reader.channels(secrets).toList()

        assertEquals(listOf("1", "2"), channels.map { (it.stream as StreamRef.ProviderId).id })
        channels.forEach { channel ->
            val fields = listOfNotNull(channel.key, channel.name, channel.groupKey, channel.logoUrl, channel.tvgId) +
                channel.headers.values + listOfNotNull(channel.catchup?.source)
            fields.forEach {
                assertFalse(it.contains("fictive-user") || it.contains("fictive-secret"), "a field holds a credential: $it")
            }
        }
    }

    @Test
    fun playbackUrlIsComposedFromTheSecretsOfEachCall() = runTest {
        val stream = reader.channels(secrets).toList().first().stream

        val first = reader.playbackUrl(stream, secrets)
        val second = reader.playbackUrl(stream, SourceSecrets.Xtream(username = "other-user", password = "other-secret"))

        assertTrue(first.contains("fictive-user") && first.contains("fictive-secret"), "credentials missing")
        assertNotEquals(first, second, "the reader kept the first secrets")
        assertEquals(1, reader.categories(secrets).size)
    }
}
