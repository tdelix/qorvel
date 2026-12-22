package io.github.zimbrel.qorvel.core.net

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Behind another app, which may use the same account, nothing is asked of a server. Real sockets, real time. */
class NetClientInFrontTest {
    private val server = MockWebServer()
    private val inFront = MutableStateFlow(true)
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO, inFront)
    private val release = CountDownLatch(1)

    @BeforeTest
    fun start() = server.start()

    @AfterTest
    fun stop() {
        release.countDown()
        server.close()
        net.close()
    }

    @Test
    fun aRequestWaitsUntilTheAppIsBackInFront() = runBlocking<Unit> {
        server.enqueue(MockResponse(body = "list"))
        inFront.value = false

        val answer = async { net.get(server.url("/list.m3u").toString()) { it.readRemainingText() } }
        delay(300)
        assertEquals(0, server.requestCount)

        inFront.value = true
        assertEquals("list", withTimeout(5_000) { answer.await() })
    }

    @Test
    fun aRequestUnderWayStopsWhenTheAppGoesBehind() = runBlocking<Unit> {
        val asked = CountDownLatch(1)
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                asked.countDown()
                release.await(5, TimeUnit.SECONDS)
                return MockResponse(body = "list")
            }
        }
        val answer = async(Dispatchers.IO) { runCatching { net.get(server.url("/list.m3u").toString()) { it.readRemainingText() } } }
        asked.await(5, TimeUnit.SECONDS)

        inFront.value = false

        assertFailsWith<NetException.Behind> { withTimeout(2_000) { answer.await() }.getOrThrow() }
    }
}

private suspend fun ByteReadChannel.readRemainingText(): String = toByteArray().decodeToString()
