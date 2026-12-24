package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.sources.MovieSource
import io.github.zimbrel.qorvel.core.sources.ReadMovie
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
class XtreamMovieUrlTest {

    private val server = MockWebServer()
    private val secrets = SourceSecrets.Xtream(FICTIVE_USER, FICTIVE_PASSWORD)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() = server.close()

    private suspend fun url(base: String = BASE, id: String = "1001", extension: String = "mkv", with: SourceSecrets = secrets, format: XtreamStreamFormat? = null) =
        reader(base, format).movieUrl(StreamRef.ProviderId(id), extension, with).toHttpUrl()

    @Test
    fun theAddressOfAMovieHasTheMovieSegmentsAndItsFile() = runBlocking<Unit> {
        val url = url()

        assertEquals(listOf("movie", FICTIVE_USER, FICTIVE_PASSWORD, "1001.mkv"), url.pathSegments)
        assertEquals(null, url.query)
    }

    @Test
    fun theExtensionIsTheMoviesAndNotTheFormatOfTheAccount() = runBlocking<Unit> {
        listOf(XtreamStreamFormat.HLS, XtreamStreamFormat.TS).forEach { format ->
            assertEquals("1001.mp4", url(extension = "mp4", format = format).pathSegments.last(), format.name)
        }
    }

    @Test
    fun theLiveAndTheReplayAddressesStillAskTheFormatOfTheAccount() = runBlocking<Unit> {
        val reader = reader(BASE, XtreamStreamFormat.HLS)

        assertEquals("1001.m3u8", reader.playbackUrl(StreamRef.ProviderId("1001"), secrets).toHttpUrl().pathSegments.last())
    }

    @Test
    fun aCredentialWithReservedCharactersStaysOneSegment() = runBlocking<Unit> {
        val tricky = SourceSecrets.Xtream("u/s er", "a/b@c&d#e?f")

        val url = url(id = "7", with = tricky)

        assertEquals(listOf("movie", "u/s er", "a/b@c&d#e?f", "7.mkv"), url.pathSegments)
        assertEquals(null, url.query)
        assertEquals(null, url.fragment)
    }

    @Test
    fun baseWithSchemePortOrPrefixIsKept() = runBlocking<Unit> {
        val url = url(base = "https://$HOST:8443/prefix")

        assertEquals("https", url.scheme)
        assertEquals(8443, url.port)
        assertEquals(listOf("prefix", "movie", FICTIVE_USER, FICTIVE_PASSWORD, "1001.mkv"), url.pathSegments)
    }

    @Test
    fun addressIsComposedOnEveryCallFromTheSecretsGivenAndSendsNoRequest() = runBlocking<Unit> {
        val reader = reader(server.url("/").toString())
        val other = SourceSecrets.Xtream("other-fictive-user", "other-fictive-pass")

        val first = reader.movieUrl(StreamRef.ProviderId("1"), "mkv", secrets).toHttpUrl()
        val second = reader.movieUrl(StreamRef.ProviderId("1"), "mkv", other).toHttpUrl()

        assertNotEquals(first.pathSegments, second.pathSegments)
        assertEquals(listOf("movie", "other-fictive-user", "other-fictive-pass", "1.mkv"), second.pathSegments)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun anExtensionThatIsNoneIsRefusedWithoutTheCredentials() = runBlocking<Unit> {
        listOf("a/b", "", "matroska", "MKV", "m p", "..").forEach { extension ->
            val failure = assertFailsWith<IllegalArgumentException>(extension) { reader(BASE).movieUrl(StreamRef.ProviderId("1"), extension, secrets) }

            assertNoCredentials(failure)
        }
    }

    @Test
    fun anIdentifierThatIsNoProviderIdentifierCannotBeAsked() {
        listOf("a/b", "a:b", "a?b", "a@b", "a=b", "", " ").forEach { id ->
            assertFailsWith<IllegalArgumentException>(id) { StreamRef.ProviderId(id) }
        }
    }

    @Test
    fun secretsOfAnotherKindAreRefusedWithoutTheirValue() = runBlocking<Unit> {
        val failure = assertFailsWith<IllegalArgumentException> {
            reader(BASE).movieUrl(StreamRef.ProviderId("1"), "mkv", SourceSecrets.Stalker(FICTIVE_USER, FICTIVE_PASSWORD))
        }

        assertNoCredentials(failure)
    }

    @Test
    fun noTextOfTheReaderOrOfAMovieTellsAnAddressOrTheAccount() {
        val reader: MovieSource = reader(BASE)
        val movie = ReadMovie("1001", "Fictive", "21", "http://posters.fictive.example/1.jpg", "mkv")

        listOf(reader.toString(), movie.toString()).forEach { text ->
            listOf(FICTIVE_USER, FICTIVE_PASSWORD, "/movie/", "posters.fictive").forEach { assertFalse(text.contains(it), "$it in $text") }
        }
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
