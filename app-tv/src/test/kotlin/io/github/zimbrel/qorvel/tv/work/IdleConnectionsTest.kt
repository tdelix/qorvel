package io.github.zimbrel.qorvel.tv.work

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionPool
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

    private companion object {
        val LONG = "0123456789".repeat(40_000)
    }
}
