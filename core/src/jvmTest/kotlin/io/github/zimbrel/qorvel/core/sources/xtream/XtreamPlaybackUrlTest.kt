package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.time.Clock
import kotlin.time.Instant

// Fictive hosts and credentials only. Addresses are compared by their decoded parts, never printed.
class XtreamPlaybackUrlTest {

    private val server = MockWebServer()
    private val secrets = SourceSecrets.Xtream(FICTIVE_USER, FICTIVE_PASSWORD)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() = server.close()

    @Test
    fun xtreamReaderIsASourceReader() {
        val reader: SourceReader = reader(BASE)

        assertEquals(XtreamReader::class, reader::class)
    }

    @Test
    fun liveAddressIsComposedAsTsByDefault() = runBlocking<Unit> {
        val url = reader(BASE).playbackUrl(StreamRef.ProviderId("1001"), secrets).toHttpUrl()

        assertEquals("http", url.scheme)
        assertEquals(HOST, url.host)
        assertEquals(8080, url.port)
        assertEquals(listOf("live", FICTIVE_USER, FICTIVE_PASSWORD, "1001.ts"), url.pathSegments)
        assertEquals(null, url.query)
    }

    @Test
    fun hlsFormatGivesAnM3u8Address() = runBlocking<Unit> {
        val url = reader(BASE, XtreamStreamFormat.HLS).playbackUrl(StreamRef.ProviderId("1001"), secrets).toHttpUrl()

        assertEquals("1001.m3u8", url.pathSegments.last())
    }

    @Test
    fun passwordWithReservedCharactersStaysOneSegment() = runBlocking<Unit> {
        val tricky = SourceSecrets.Xtream(FICTIVE_USER, "a/b@c&d#e?f")

        val url = reader(BASE).playbackUrl(StreamRef.ProviderId("7"), tricky).toHttpUrl()

        assertEquals(listOf("live", FICTIVE_USER, "a/b@c&d#e?f", "7.ts"), url.pathSegments)
        assertEquals(null, url.query)
        assertEquals(null, url.fragment)
    }

    @Test
    fun baseWithSchemePortTrailingSlashOrPrefixIsKept() = runBlocking<Unit> {
        val cases = mapOf(
            "https://$HOST" to listOf("live", FICTIVE_USER, FICTIVE_PASSWORD, "1.ts"),
            "https://$HOST:8443/" to listOf("live", FICTIVE_USER, FICTIVE_PASSWORD, "1.ts"),
            "http://$HOST:8080/panel" to listOf("panel", "live", FICTIVE_USER, FICTIVE_PASSWORD, "1.ts"),
            "http://$HOST:8080/panel/" to listOf("panel", "live", FICTIVE_USER, FICTIVE_PASSWORD, "1.ts"),
        )
        for ((base, segments) in cases) {
            val url = reader(base).playbackUrl(StreamRef.ProviderId("1"), secrets).toHttpUrl()

            assertEquals(base.toHttpUrl().scheme, url.scheme, base)
            assertEquals(base.toHttpUrl().port, url.port, base)
            assertEquals(segments, url.pathSegments, base)
        }
    }

    @Test
    fun addressIsComposedOnEveryCallFromTheSecretsGiven() = runBlocking<Unit> {
        val reader = reader(BASE)
        val other = SourceSecrets.Xtream("other-fictive-user", "other-fictive-pass")

        val first = reader.playbackUrl(StreamRef.ProviderId("1"), secrets).toHttpUrl()
        val second = reader.playbackUrl(StreamRef.ProviderId("1"), other).toHttpUrl()

        assertNotEquals(first.pathSegments, second.pathSegments)
        assertEquals(listOf("live", "other-fictive-user", "other-fictive-pass", "1.ts"), second.pathSegments)
        val text = reader.toString()
        assertFalse(text.contains(FICTIVE_USER) || text.contains("other-fictive"), "reader keeps a credential")
    }

    @Test
    fun composingTheAddressSendsNoRequest() = runBlocking<Unit> {
        reader(server.url("/").toString()).playbackUrl(StreamRef.ProviderId("1"), secrets)

        assertEquals(0, server.requestCount)
    }

    @Test
    fun addressStreamRefIsRefusedWithoutItsValue() = runBlocking<Unit> {
        val failure = assertFailsWith<IllegalArgumentException> {
            reader(BASE).playbackUrl(StreamRef.Address("http://$HOST/live/$FICTIVE_USER/$FICTIVE_PASSWORD/1.ts"), secrets)
        }

        assertNoCredentials(failure)
    }

    @Test
    fun secretsOfAnotherKindAreRefusedWithoutTheirValue() = runBlocking<Unit> {
        val failure = assertFailsWith<IllegalArgumentException> {
            reader(BASE).playbackUrl(StreamRef.ProviderId("1"), SourceSecrets.Stalker(FICTIVE_USER, FICTIVE_PASSWORD))
        }

        assertNoCredentials(failure)
    }

    private fun reader(baseUrl: String, format: XtreamStreamFormat? = null): XtreamReader {
        val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
        val clock = FixedClock(Instant.fromEpochSeconds(0))
        return if (format == null) XtreamReader(baseUrl, net, clock) else XtreamReader(baseUrl, net, clock, format)
    }

    private fun assertNoCredentials(failure: Throwable) {
        val text = failure.message.orEmpty() + failure.toString()
        assertFalse(text.contains(FICTIVE_USER) || text.contains(FICTIVE_PASSWORD), "leaks a credential")
    }

    private class FixedClock(private val instant: Instant) : Clock {
        override fun now(): Instant = instant
    }

    private companion object {
        const val HOST = "fictive.example"
        const val BASE = "http://$HOST:8080"
        const val FICTIVE_USER = "fictive-user"
        const val FICTIVE_PASSWORD = "fictive-pass"
    }
}
