package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.TitleFacts
import io.github.zimbrel.qorvel.core.sources.isMovieExtension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.BufferedSink
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

// Fictive provider answers only (resources/xtream/vod_*.json), served by a local MockWebServer.
class XtreamMovieReaderTest {

    private val server = MockWebServer()
    private val secrets = SourceSecrets.Xtream(FICTIVE_USER, FICTIVE_PASSWORD)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() = server.close()

    @Test
    fun movieCategoriesComeInDeliveryOrderWithoutThoseThatHaveNoKey() = runBlocking<Unit> {
        serve("vod_categories.json")

        val categories = reader().movieCategories(secrets)

        assertEquals(
            listOf(ReadCategory("21", "Fictive Drama", 0), ReadCategory("22", "Fictive Comedy", 1), ReadCategory("23", "Fictive Action", 2)),
            categories,
        )
        assertEquals("get_vod_categories", server.takeRequest().url.queryParameter("action"))
    }

    @Test
    fun moviesCarryTheirIdentifierNameCategoryPosterAndExtension() = runBlocking<Unit> {
        serve("vod_streams.json")

        val movies = reader().movies(secrets).toList()

        assertEquals(
            listOf(
                ReadMovie("2001", "Fictive Film One", "21", "http://posters.fictive.example/one.jpg", "mkv", TitleFacts(Instant.fromEpochSeconds(1_700_000_000), rating = 7.5)),
                // A number sent as text, an extension in capitals.
                ReadMovie("2002", "Fictive Film Two", "22", "https://posters.fictive.example/two.jpg", "mp4"),
                ReadMovie("2003", "Fictive Film Three", "21", null, "avi"),
                // A poster that is no web address is none.
                ReadMovie("2004", "Fictive Film Four", "23", null, "mp4"),
                // An empty list in place of a value, a null poster.
                ReadMovie("2011", "Fictive Film Eleven é", null, null, "mp4"),
                ReadMovie("2013", "", null, null, "ts"),
                // A long name is read whole: the bound is that of what is stored.
                ReadMovie("2014", "L".repeat(3000), "21", null, "mkv"),
            ),
            movies,
        )
        assertEquals("get_vod_streams", server.takeRequest().url.queryParameter("action"))
    }

    @Test
    fun entriesWithoutAUsableIdentifierOrExtensionAreSkippedAndCounted() = runBlocking<Unit> {
        serve("vod_streams.json")
        var skipped = -1

        val keys = reader().movies(secrets) { skipped = it }.toList().map { it.key }

        assertEquals(listOf("2001", "2002", "2003", "2004", "2011", "2013", "2014"), keys)
        // No extension, a bad one, a long one, an empty one, no stream_id, an identifier that holds an address, a null extension.
        assertEquals(7, skipped)
    }

    @Test
    fun theAddressTheProviderGivesIsReadNowhere() = runBlocking<Unit> {
        serve("vod_streams.json")

        val movies = reader().movies(secrets).toList()

        assertTrue(movies.isNotEmpty())
        movies.forEach { movie ->
            val text = movie.toString()
            listOf(FICTIVE_USER, FICTIVE_PASSWORD, "direct.fictive.example", "posters.fictive.example", "/movie/").forEach {
                assertFalse(text.contains(it), "$it in $text")
            }
        }
        assertEquals(setOf("key", "name", "categoryKey", "posterUrl", "extension", "facts"), ReadMovie::class.java.declaredFields.map { it.name }.toSet())
    }

    @Test
    fun anExtensionIsLowercaseLettersAndDigitsOfOneToFive() {
        listOf("mkv", "mp4", "m4v", "ts", "a1b2c", "7").forEach { assertTrue(isMovieExtension(it), it) }
        listOf("", "MKV", "matroska", "m/p4", "mp 4", "mp4.", "é", "..").forEach { assertFalse(isMovieExtension(it), it) }
    }

    /** The catalogue is asked for whole: two requests, the second once the first is over, and none per category. */
    @Test
    fun aCatalogueTakesTwoRequestsAndNoneForACategory() = runBlocking<Unit> {
        val seen = Collections.synchronizedList(mutableListOf<RecordedRequest>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                return when (request.url.queryParameter("action")) {
                    "get_vod_categories" -> MockResponse(body = resource("vod_categories.json"))
                    "get_vod_streams" -> MockResponse(body = resource("vod_streams.json"))
                    else -> MockResponse(code = 404)
                }
            }
        }
        val reader = reader()

        reader.movieCategories(secrets)
        reader.movies(secrets).toList()

        assertEquals(listOf("get_vod_categories", "get_vod_streams"), seen.map { it.url.queryParameter("action") })
        seen.forEach { assertNull(it.url.queryParameter("category_id"), "a request for one category") }
    }

    /** What the limiter does is the pacing test's: here, that the movie requests go through it, like those of the live part. */
    @Test
    fun theMovieRequestsGoThroughThePerHostLimiter() = runBlocking<Unit> {
        val arrivals = Collections.synchronizedList(mutableListOf<Long>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                arrivals += System.nanoTime() / 1_000_000
                return MockResponse(body = "[]")
            }
        }
        val reader = reader()

        List(4) { n -> async { if (n % 2 == 0) reader.movieCategories(secrets) else reader.movies(secrets).toList() } }.awaitAll()

        val times = arrivals.sorted()
        assertEquals(4, times.size)
        // One departure every 250 ms at most: four requests span at least three spacings, less some margin for the clock.
        assertTrue(times.last() - times.first() >= 600, "four requests in ${times.last() - times.first()} ms")
    }

    @Test
    fun anEmptyListIsACatalogueWithoutMovies() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body("[]").build())
        server.enqueue(MockResponse.Builder().body("[]").build())

        assertEquals(emptyList(), reader().movieCategories(secrets))
        assertEquals(emptyList(), reader().movies(secrets).toList())
    }

    @Test
    fun refusedStatusIsAuthRefusedOnBothCalls() = runBlocking<Unit> {
        for (code in listOf(401, 403)) {
            server.enqueue(MockResponse.Builder().code(code).body("""{"user_info":{"username":"$FICTIVE_USER"}}""").build())
            assertNoCredentials(assertFailsWith<XtreamException.AuthRefused> { reader().movieCategories(secrets) })
            server.enqueue(MockResponse.Builder().code(code).body("""{"user_info":{"username":"$FICTIVE_USER"}}""").build())
            val failure = assertFailsWith<XtreamException.AuthRefused> { reader().movies(secrets).toList() }
            assertNoCredentials(failure.cause ?: failure)
        }
    }

    @Test
    fun anAccountObjectInPlaceOfTheListIsARefusalOrAnExpiredAccount() = runBlocking<Unit> {
        serve("user_info_refused.json")
        assertFailsWith<XtreamException.AuthRefused> { reader().movies(secrets).toList() }
        serve("user_info_expired_status.json")
        assertFailsWith<XtreamException.AccountExpired> { reader().movieCategories(secrets) }
        serve("user_info_expired_date.json")
        assertFailsWith<XtreamException.AccountExpired> { reader().movies(secrets).toList() }
    }

    @Test
    fun anAnswerThatIsNoListFailsAsInvalid() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body("""{"fictive":1}""").build())

        assertIs<XtreamException.InvalidResponse>(assertFails { reader().movies(secrets).toList() }.let { it.cause ?: it })
    }

    @Test
    fun aBodyCutShortIsANetworkFailureAndNotAShorterList() = runBlocking<Unit> {
        val sent = """[{"name":"Fictive One","stream_id":2001,"container_extension":"mkv"},{"name":"Fic"""
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = 4096L

            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8(sent)
                sink.flush()
            }
        }).onResponseEnd(SocketEffect.ShutdownConnection).build())
        var skipped: Int? = null

        val failure = assertFails { reader().movies(secrets) { skipped = it }.toList() }

        assertIs<NetException>(failure)
        assertNull(skipped, "a list cut short was told as read")
    }

    /** The movies are no part of what makes a source work: a server that rested after a failure is not asked for them. */
    @Test
    fun aServerThatRestsAfterAFailureIsNotAskedForMovies() = runBlocking<Unit> {
        val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
        val reader = XtreamReader(server.url("/").toString(), net, Clock.System)
        server.enqueue(MockResponse.Builder().code(503).build())
        assertFailsWith<NetException.HttpStatus> { net.get(server.url("/player_api.php").toString()) { } }
        val before = server.requestCount

        assertFailsWith<NetException.Resting> { reader.movieCategories(secrets) }
        assertFailsWith<NetException.Resting> { reader.movies(secrets).toList() }

        assertEquals(before, server.requestCount)
        net.close()
    }

    @Test
    fun noFailureNorTextOfTheReaderTellsTheAccount() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body("""[{"stream_id":1,"name":"x"""").build())
        server.enqueue(MockResponse.Builder().code(500).build())

        assertNoCredentials(assertFails { reader().movies(secrets).toList() }.let { it.cause ?: it })
        assertNoCredentials(assertFails { reader().movieCategories(secrets) })
        assertFalse(reader().toString().contains(FICTIVE_USER))
    }

    @Test
    fun secretsOfAnotherKindAreRefusedWithoutTheirValue() = runBlocking<Unit> {
        val other = SourceSecrets.M3u("http://fictive.example/get.php?username=$FICTIVE_USER")

        assertNoCredentials(assertFailsWith<IllegalArgumentException> { reader().movieCategories(other) })
        assertNoCredentials(assertFailsWith<IllegalArgumentException> { reader().movies(other) })
    }

    private fun reader() = XtreamReader(
        baseUrl = server.url("/").toString(),
        net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO),
        clock = Clock.System,
    )

    private fun resource(name: String) = checkNotNull(javaClass.getResource("/xtream/$name")) { name }.readText()

    private fun serve(resource: String) = server.enqueue(MockResponse.Builder().body(resource(resource)).build())

    private suspend fun assertFails(block: suspend () -> Unit): Throwable =
        runCatching { block() }.exceptionOrNull() ?: throw AssertionError("expected a failure")

    private fun assertNoCredentials(failure: Throwable) {
        val texts = listOf(failure.message.orEmpty(), failure.toString())
        val forms = listOf(FICTIVE_USER, FICTIVE_PASSWORD, "p%40ss", "p@ss")
        texts.forEach { text -> forms.forEach { assertFalse(text.contains(it), "leaks a credential: $text") } }
    }

    private companion object {
        const val FICTIVE_USER = "fictive-user"
        const val FICTIVE_PASSWORD = "p@ss&x#1"
    }
}
