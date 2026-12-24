package io.github.zimbrel.qorvel.tv.player

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.ConnectionPool
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

/** What the panel of a movie and the server of its file are asked, part after part. Fictive values only. */
class ReachedAddressTest {
    private val time = TestTimeSource()
    private val asked = CopyOnWriteArrayList<String>()
    private val given = AtomicInteger()

    /** The headers of each request to the server of the file. */
    private val sent = CopyOnWriteArrayList<Map<String, List<String>>>()

    /** The status of each address given, by its number; good without one. */
    private val statuses = ConcurrentHashMap<String, Int>()
    private val files = server { request ->
        val token = request.url.queryParameter("t")!!
        asked += "file $token"
        sent += request.headers.toMultimap()
        MockResponse(code = statuses[token] ?: 206)
    }
    private var to = files.url("/file").toString()
    private val panel = server { request ->
        if (request.url.encodedPath == "/file") {
            sent += request.headers.toMultimap()
            MockResponse(code = 206)
        } else {
            asked += "panel"
            MockResponse(code = 302, headers = headersOf("Location", "$to?t=${given.incrementAndGet()}"))
        }
    }
    private val okHttp = OkHttpClient()

    private fun server(answer: (RecordedRequest) -> MockResponse) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request)
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }

    @After
    fun tearDown() {
        panel.close()
        files.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun OkHttpClient.ask(url: String = panel.url("/movie").toString()): Int = newCall(Request.Builder().url(url).build()).execute().use { it.code }

    private fun OkHttpClient.askAsAnAccount(range: String) {
        val request = Request.Builder().url(panel.url("/movie")).header("Range", range)
        ACCOUNT.forEach { (name, value) -> request.header(name, value) }
        newCall(request.build()).execute().close()
    }

    private fun askedFor(what: () -> Unit): List<String> {
        asked.clear()
        what()
        return asked.toList()
    }

    @Test
    fun onlyTheFirstPartGoesThroughTheRedirect() {
        val client = ReachedAddress(time) { true }.askedThrough(okHttp)
        assertEquals(listOf("panel", "file 1", "file 1", "file 1"), askedFor { repeat(3) { client.ask() } })
    }

    @Test
    fun anAddressNoLongerGoodIsReplacedOnceThenEachPartGoesThroughTheRedirect() {
        for (status in listOf(401, 403, 404, 410)) {
            given.set(0)
            statuses.clear()
            val client = ReachedAddress(time) { true }.askedThrough(okHttp)
            client.ask()
            statuses["1"] = status
            assertEquals("$status", listOf("file 1", "panel", "file 2"), askedFor { assertEquals(206, client.ask()) })
            assertEquals("$status, after", listOf("panel", "file 3"), askedFor { client.ask() })
        }
    }

    /** As before: the player is told, and nothing more is asked. */
    @Test
    fun aRefusalOfTheNewAddressTooIsTheAnswer() {
        val client = ReachedAddress(time) { true }.askedThrough(okHttp)
        client.ask()
        statuses["1"] = 403
        statuses["2"] = 403
        assertEquals(listOf("file 1", "panel", "file 2"), askedFor { assertEquals(403, client.ask()) })
    }

    @Test
    fun anAddressThatFailsInAnyOtherWayIsLeftForTheRestOfThePlay() {
        listOf(500, 458, 509).forEach { status ->
            statuses.clear()
            given.set(0)
            val client = ReachedAddress(time) { true }.askedThrough(okHttp)
            client.ask()
            statuses["1"] = status
            assertEquals("$status", listOf("file 1", "panel", "file 2"), askedFor { assertEquals(206, client.ask()) })
            assertEquals("$status", listOf("panel", "file 3"), askedFor { client.ask() })
        }
    }

    @Test
    fun aServerThatFailsAnywayIsAskedOnceMoreAtMost() {
        val client = ReachedAddress(time) { true }.askedThrough(okHttp)
        client.ask()
        listOf("1", "2", "3").forEach { statuses[it] = 500 }
        assertEquals(listOf("file 1", "panel", "file 2"), askedFor { assertEquals(500, client.ask()) })
        assertEquals(listOf("panel", "file 3"), askedFor { assertEquals(500, client.ask()) })
    }

    /** Too many requests, or a part the file does not have: the address of the item would be answered the same. */
    @Test
    fun aRefusalThatIsNotOfTheAddressIsTheAnswer() {
        val client = ReachedAddress(time) { true }.askedThrough(okHttp)
        client.ask()
        listOf(429, 416).forEach { status ->
            statuses["1"] = status
            assertEquals(listOf("file 1"), askedFor { assertEquals(status, client.ask()) })
        }
    }

    @Test
    fun aServerThatRefusesTheConnectionIsLeft() {
        val gone = server { MockResponse(code = 206) }
        val address = to
        to = gone.url("/file").toString()
        val client = ReachedAddress(time) { true }.askedThrough(okHttp.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build())
        client.ask()
        gone.close()
        to = address
        assertEquals(listOf("panel", "file 2"), askedFor { assertEquals(206, client.ask()) })
    }

    @Test
    fun anAddressThatMayHaveExpiredIsNotAsked() {
        val client = ReachedAddress(time) { true }.askedThrough(okHttp)
        client.ask()
        time += ReachedAddress.KEPT_FOR - 1.milliseconds
        assertEquals(listOf("file 1"), askedFor { client.ask() })
        time += 1.milliseconds
        assertEquals(listOf("panel", "file 2", "file 2"), askedFor { repeat(2) { client.ask() } })
    }

    /** Its credentials are for the panel alone. */
    @Test
    fun anotherServerIsSentWhatTheRedirectSendsItAndNoCredentials() {
        val client = ReachedAddress(time) { true }.askedThrough(okHttp)
        client.askAsAnAccount("bytes=0-")
        client.askAsAnAccount("bytes=40-")
        assertEquals(listOf(listOf("bytes=0-"), listOf("bytes=40-")), sent.map { it["range"] })
        val (redirected, direct) = sent.map { it - "range" }
        assertEquals("through the redirect", null, redirected["authorization"])
        assertEquals("as OkHttp leaves the others", listOf("a=1") to listOf("http://page.invalid/"), redirected["cookie"] to redirected["referer"])
        assertEquals(redirected, direct)
    }

    @Test
    fun theServerOfThePanelIsStillSentTheCredentials() {
        to = panel.url("/file").toString()
        val client = ReachedAddress(time) { true }.askedThrough(okHttp)
        client.askAsAnAccount("bytes=0-")
        client.askAsAnAccount("bytes=40-")
        val (redirected, direct) = sent.map { it - "range" }
        assertEquals(listOf("fictive"), redirected["authorization"])
        assertEquals(redirected, direct)
    }

    @Test
    fun nothingIsKeptOnceThePlayIsOver() {
        val reached = ReachedAddress(time) { true }
        val client = reached.askedThrough(okHttp)
        client.ask()
        reached.forget()
        assertEquals(listOf("panel", "file 2"), askedFor { client.ask() })
    }

    @Test
    fun thePlaylistOfAMovieAndItsOtherAddressesAreAskedAsTheyAre() {
        val playlist = ReachedAddress(time) { false }.askedThrough(okHttp)
        playlist.ask()
        assertEquals(listOf("panel", "file 2"), askedFor { playlist.ask() })
        val client = ReachedAddress(time) { true }.askedThrough(okHttp)
        client.ask()
        assertEquals("another address", listOf("panel", "file 4"), askedFor { client.ask(panel.url("/other").toString()) })
    }

    private companion object {
        val ACCOUNT = mapOf("Authorization" to "fictive", "Cookie" to "a=1", "Referer" to "http://page.invalid/", "User-Agent" to "QorveL-Test/1.0")
    }
}
