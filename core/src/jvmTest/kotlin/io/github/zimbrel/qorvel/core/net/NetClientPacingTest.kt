package io.github.zimbrel.qorvel.core.net

import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.measureTime

/**
 * A panel may bar an account for a burst of requests: what it sees of the app, whatever asks. Real sockets, real time.
 * Fictive values only.
 */
class NetClientPacingTest {
    private val panel = MockWebServer()
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)

    /** When each request reached the panel, in milliseconds, and the most it had at once. */
    private val arrivals = Collections.synchronizedList(mutableListOf<Long>())
    private val running = AtomicInteger()
    private val most = AtomicInteger()
    private var status = 200
    private var listed = 1

    @BeforeTest
    fun start() {
        panel.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                arrivals += System.nanoTime() / 1_000_000
                most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                try {
                    Thread.sleep(ANSWERED_IN)
                } finally {
                    running.decrementAndGet()
                }
                return MockResponse(code = status, body = answerTo(request))
            }
        }
        panel.start()
    }

    @AfterTest
    fun stop() {
        panel.close()
        net.close()
    }

    private fun answerTo(request: RecordedRequest): String = when (request.url.queryParameter("action")) {
        "get_live_categories", "get_vod_categories" -> """[{"category_id":"1","category_name":"News"}]"""
        "get_live_streams" -> (1..listed).joinToString(",", "[", "]") { """{"stream_id":"$it","name":"Channel $it","category_id":"1"}""" }
        "get_short_epg" -> """{"epg_listings":[]}"""
        else -> """{"user_info":{"auth":1,"status":"Active"},"server_info":{}}"""
    }

    /** The most requests that reached the panel within any [window] milliseconds. */
    private fun mostWithin(window: Long): Int {
        val times = arrivals.toList().sorted()
        return times.indices.maxOfOrNull { first -> times.count { it >= times[first] && it < times[first] + window } } ?: 0
    }

    private fun assertNoBurst() {
        assertTrue(most.get() <= 2, "${most.get()} requests at once")
        assertTrue(mostWithin(WINDOW_MS) <= 4, "${mostWithin(WINDOW_MS)} requests within $WINDOW_MS ms")
    }

    private val reader get() = XtreamReader(panel.url("/").toString(), net, Clock.System)

    @Test
    fun aListBrowsedFastAsksThePanelAtAPaceItAllows() = runBlocking<Unit> {
        val secrets = SourceSecrets.Xtream("fictive-user", "fictive-pass")
        (1..12).map { channel -> async { reader.shortGuide("$channel", secrets) } }.awaitAll()

        assertEquals(12, arrivals.size)
        assertNoBurst()
    }

    @Test
    fun anImportAsksThePanelAtAPaceItAllows() = runBlocking<Unit> {
        val secrets = SourceSecrets.Xtream("fictive-user", "fictive-pass")
        val reader = reader
        val started = System.nanoTime()
        listOf(
            async { reader.accountInfo(secrets) },
            async { reader.categories(secrets) },
            async { reader.channels(secrets).toList() },
            async { reader.accountInfo(secrets) },
            async { reader.categories(secrets) },
            async { reader.channels(secrets).toList() },
        ).awaitAll()

        println("6 requests of an import took ${(System.nanoTime() - started) / 1_000_000} ms")
        assertNoBurst()
    }

    /** The pace costs an import its few requests' spacing, whatever the size of its list: one answer holds every channel. */
    @Test
    fun anImportOf50000ChannelsLosesOnlyTheSpacingOfItsRequests() = runBlocking<Unit> {
        listed = 50_000
        val secrets = SourceSecrets.Xtream("fictive-user", "fictive-pass")
        val unpaced = HostPacer(atOnce = Int.MAX_VALUE, spacing = Duration.ZERO, rest = Duration.ZERO, time = TimeSource.Monotonic)
        val took = listOf(unpaced, HostPacer()).map { pacer ->
            NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO, pacer = pacer).use { client ->
                val reader = XtreamReader(panel.url("/").toString(), client, Clock.System)
                measureTime {
                    reader.accountInfo(secrets)
                    reader.categories(secrets)
                    assertEquals(listed, reader.channels(secrets).count())
                }
            }
        }

        println("An import of $listed channels took ${took[0]} unpaced, ${took[1]} paced")
        assertTrue(took[1] - took[0] < 2.seconds, "the pace cost ${took[1] - took[0]}")
    }

    @Test
    fun aPanelThatAnsweredAFailureIsAskedOnlyWhatCannotWait() = runBlocking<Unit> {
        status = 503
        assertFailsWith<NetException.HttpStatus> { net.get(panel.url("/player_api.php").toString()) { } }

        assertFailsWith<NetException.Resting> { net.get(panel.url("/logo.png").toString(), kind = RequestKind.PICTURE) { } }
        assertEquals(1, arrivals.size, "an optional request reached the panel")

        status = 200
        net.get(panel.url("/player_api.php").toString()) { }
        assertEquals(2, arrivals.size)
    }

    /** A panel may guard its images alone: the programmes and the movies are asked for all the same. */
    @Test
    fun aRefusedLogoLeavesTheProgrammesAndTheMovies() = runBlocking<Unit> {
        val secrets = SourceSecrets.Xtream("fictive-user", "fictive-pass")
        status = 403
        assertFailsWith<NetException.HttpStatus> { net.get(panel.url("/logo.png").toString(), kind = RequestKind.PICTURE) { } }
        status = 200

        assertEquals(emptyList(), reader.shortGuide("1", secrets))
        assertEquals(1, reader.movieCategories(secrets).size)
        assertFailsWith<NetException.Resting> { net.get(panel.url("/other.png").toString(), kind = RequestKind.PICTURE) { } }
        assertEquals(3, arrivals.size)
    }

    @Test
    fun aPanelAskedTooMuchForLogosIsLeftAlone() = runBlocking<Unit> {
        val secrets = SourceSecrets.Xtream("fictive-user", "fictive-pass")
        status = 429
        assertFailsWith<NetException.HttpStatus> { net.get(panel.url("/logo.png").toString(), kind = RequestKind.PICTURE) { } }
        status = 200

        assertFailsWith<NetException.Resting> { reader.shortGuide("1", secrets) }
        assertFailsWith<NetException.Resting> { reader.movieCategories(secrets) }
        assertEquals(1, arrivals.size)
        // The list of a source is always sent: no refresh fails for the rest.
        assertEquals(1, reader.categories(secrets).size)
        reader.channels(secrets).count()
        assertEquals(3, arrivals.size)
    }

    /** The wait behind others is not the server's: a logo late in the queue has its whole time. */
    @Test
    fun aLimitRunsFromTheStartOfARequest() = runBlocking<Unit> {
        List(4) { async { net.get(panel.url("/$it.png").toString(), kind = RequestKind.PICTURE, limit = 1.seconds) { } } }.awaitAll()
        assertEquals(4, arrivals.size)

        assertFailsWith<NetException.RequestTimeout> { net.get(panel.url("/slow.png").toString(), limit = (ANSWERED_IN / 3).milliseconds) { } }
    }

    @Test
    fun anotherServerIsNotHeldBack() = runBlocking<Unit> {
        status = 503
        assertFailsWith<NetException.HttpStatus> { net.get(panel.url("/player_api.php").toString()) { } }
        MockWebServer().use { other ->
            other.enqueue(MockResponse(body = "logo"))
            other.start()
            net.get(other.url("/logo.png").toString(), kind = RequestKind.PICTURE) { }
            assertEquals(1, other.requestCount)
        }
    }

    private companion object {
        const val ANSWERED_IN = 300L

        /** Shorter than a second: what arrives within one, the network giving or taking a few milliseconds. */
        const val WINDOW_MS = 900L
    }
}
