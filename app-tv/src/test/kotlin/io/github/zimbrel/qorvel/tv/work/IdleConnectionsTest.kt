package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionPool
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** What waits in the pool once a request is done, over a real server. */
class IdleConnectionsTest {
    private val server = MockWebServer()
    private val pool = ConnectionPool()
    private val asked = mutableListOf<String>()
    private var isUnwanted = true
    private val okHttp = OkHttpClient.Builder().connectionPool(pool).eventListener(IdleConnections(pool) { asked += it; isUnwanted }).build()

    @Before
    fun start() = server.start()

    @After
    fun tearDown() {
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        pool.evictAll()
    }

    private fun ask(): Response = okHttp.newCall(Request.Builder().url(server.url("/")).build()).execute()

    private fun Response.read() = use { it.body.string() }

    @Test
    fun theConnectionOfARequestThatIsDoneIsClosed() {
        server.enqueue(MockResponse(body = "short"))
        assertEquals("short", ask().read())
        assertEquals(0, pool.connectionCount())
        assertEquals("told of its server", listOf(server.hostName), asked)
    }

    @Test
    fun aRequestUnderWayGoesOn() {
        server.enqueue(MockResponse.Builder().body(LONG).throttleBody(LONG.length / 4L, 100, TimeUnit.MILLISECONDS).build())
        server.enqueue(MockResponse(body = "short"))
        val long = ask()
        assertEquals("short", ask().read())
        assertEquals("the one under way alone", 1, pool.connectionCount())
        assertEquals(LONG, long.read())
        assertEquals(0, pool.connectionCount())
    }

    @Test
    fun aConnectionThatMayWaitServesTheNextRequest() {
        isUnwanted = false
        repeat(2) { server.enqueue(MockResponse(body = "short")) }
        repeat(2) { ask().read() }
        assertEquals(listOf(0, 1), List(2) { server.takeRequest().exchangeIndex })
        assertEquals(1, pool.connectionCount())
    }

    /** A picture may be sent on to the server of the stream too: the connection that waits is to that one. */
    @Test
    fun noConnectionStaysToTheServerARequestWasRedirectedTo() {
        val okHttp = okHttp.newBuilder().eventListener(IdleConnections(pool) { it == SEGMENTS }).build()
        server.enqueue(MockResponse(code = 302, headers = headersOf("Location", "http://$SEGMENTS:${server.port}/")))
        server.enqueue(MockResponse(body = "short"))
        okHttp.newCall(Request.Builder().url("http://$LIST:${server.port}/").build()).execute().read()
        assertEquals(0, pool.connectionCount())
    }

    /** One server under two names, as a list and its segments may be on two. */
    @Test
    fun noConnectionStaysToAnyServerOfTheStream() {
        val gate = StreamGate()
        val okHttp = okHttp.newBuilder().eventListener(IdleConnections(pool, gate.pacer::isStreaming)).build()
        fun ask(name: String) = okHttp.newCall(Request.Builder().url("http://$name:${server.port}/").build()).execute()
        fun stream(play: Long, name: String) {
            gate.enter(play)
            runBlocking { gate.pacer.spaced(name, server.port) }
            gate.leave(play)
        }
        repeat(3) { server.enqueue(MockResponse(body = "short")) }
        val first = gate.ticket()
        stream(first, LIST)
        stream(first, SEGMENTS)
        ask(SEGMENTS).read()
        assertEquals("the segments", 0, pool.connectionCount())
        ask(LIST).read()
        assertEquals("the list", 0, pool.connectionCount())

        stream(gate.ticket(), SEGMENTS)
        ask(LIST).read()
        assertEquals("no longer of the stream", 1, pool.connectionCount())
    }

    private companion object {
        const val LIST = "localhost"
        const val SEGMENTS = "127.0.0.1"

        val LONG = "0123456789".repeat(40_000)
    }
}
