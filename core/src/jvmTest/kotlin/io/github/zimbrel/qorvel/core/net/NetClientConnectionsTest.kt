package io.github.zimbrel.qorvel.core.net

import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

/**
 * What the client leaves of a connection once an answer is done with: never one half read, which a server would keep counting, and
 * which the next request on it would read as its own answer. In real time, over a real server.
 */
class NetClientConnectionsTest {

    private val server = MockWebServer()
    private val okHttp = OkHttpClient()
    private val client = NetClient(okHttp, NetConfig("1.0"), Dispatchers.IO)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() {
        client.close()
        server.close()
        okHttp.connectionPool.evictAll()
    }

    private fun get(path: String): String = runBlocking { client.get(server.url(path).toString()) { String(it.toByteArray()) } }

    /**
     * A redirect comes with a body of its own, which is read to its end before the connection goes on to the next hop: even one
     * that comes a moment after its headers, which the engine would otherwise drop with its connection.
     */
    @Test
    fun aRedirectLeavesItsConnectionWholeForTheNextRequest() {
        server.enqueue(
            MockResponse.Builder().code(302).addHeader("Location", "/list.m3u").body("moved elsewhere").bodyDelay(LATE, MILLISECONDS).build(),
        )
        server.enqueue(MockResponse(body = "#EXTM3U"))
        assertEquals("#EXTM3U", get("/get.php"))
        server.takeRequest()
        val followed = server.takeRequest()
        assertEquals(listOf(0, 1), listOf(followed.connectionIndex, followed.exchangeIndex), "on the same connection, read to its end")
    }

    @Test
    fun aStatusOfFailureLeavesItsConnectionWholeForTheNextRequest() {
        server.enqueue(MockResponse.Builder().code(503).body("unavailable for now").bodyDelay(LATE, MILLISECONDS).build())
        server.enqueue(MockResponse(body = "#EXTM3U"))
        assertFailsWith<NetException.HttpStatus> { get("/get.php") }
        assertEquals("#EXTM3U", get("/get.php"))
        server.takeRequest()
        val next = server.takeRequest()
        assertEquals(listOf(0, 1), listOf(next.connectionIndex, next.exchangeIndex))
    }

    /** What the consumer did not read is not read by the next request: its connection is closed instead. */
    @Test
    fun aBodyLeftBeforeItsEndClosesItsConnection() {
        server.enqueue(MockResponse.Builder().body(Buffer().write(ByteArray(BIG))).build())
        server.enqueue(MockResponse(body = "#EXTM3U"))
        runBlocking { client.get(server.url("/xmltv.php").toString()) { it.readAvailable(ByteArray(1024)) } }
        assertEquals("#EXTM3U", get("/get.php"))
        server.takeRequest()
        val next = server.takeRequest()
        assertNotEquals(0, next.connectionIndex)
        assertEquals(0, next.exchangeIndex)
        assertEquals(1, okHttp.connectionPool.connectionCount(), "nothing of the first connection left in the pool")
    }

    private companion object {
        /** Far more than a client reads to free a connection it is done with. */
        const val BIG = 16 * 1024 * 1024

        /** Long after the headers of an answer have been read, in milliseconds. */
        const val LATE = 300L
    }
}
