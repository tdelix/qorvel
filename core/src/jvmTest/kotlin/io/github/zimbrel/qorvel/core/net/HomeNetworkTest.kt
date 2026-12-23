package io.github.zimbrel.qorvel.core.net

import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the system keeps the app away from, told apart from a server that does not answer. The servers are on this machine, their names fictive. */
class HomeNetworkTest {

    private val server = MockWebServer()
    private var isClosed = true
    private val looked = mutableListOf<String>()
    private val network = HomeNetwork(Dispatchers.IO, ::addressesOf) { isClosed }
    private var waited = 0

    // On this machine whatever the name; what the network makes of it is the business of [addressesOf].
    private val okHttp = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String) = listOf(InetAddress.getLoopbackAddress())
        })
        .addInterceptor(network.watch)
        .addInterceptor { chain -> waited = chain.connectTimeoutMillis(); chain.proceed(chain.request()) }
        .build()
    private val client = NetClient(okHttp, NetConfig("1.0"), Dispatchers.IO)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() {
        client.close()
        server.close()
        okHttp.connectionPool.evictAll()
    }

    private fun addressesOf(host: String): List<InetAddress> {
        looked += host
        return when (host) {
            "nas.example" -> listOf(InetAddress.getByName("192.168.1.20"))
            "both.example" -> listOf(InetAddress.getByName("203.0.113.7"), InetAddress.getByName("fd00::20"))
            "far.example" -> listOf(InetAddress.getByName("203.0.113.7"))
            else -> throw UnknownHostException()
        }
    }

    private fun get(host: String): String = runBlocking { client.get("http://$host:${server.port}/list.m3u") { String(it.toByteArray()) } }

    @Test
    fun theRangesOfAHomeAreToldFromTheRest() {
        val home = listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.1", "169.254.3.4", "100.64.0.1", "100.127.255.254", "fe80::1", "fc00::1", "fd12:3456::1")
        val rest = listOf("127.0.0.1", "::1", "172.15.0.1", "172.32.0.1", "100.63.0.1", "100.128.0.1", "192.169.0.1", "203.0.113.7", "2001:db8::1")
        assertEquals(home, home.filter { InetAddress.getByName(it).isOfHome() })
        assertEquals(emptyList(), rest.filter { InetAddress.getByName(it).isOfHome() })
    }

    @Test
    fun aHostIsShutOffByWhereItIsAndOnlyWhileTheNetworkIsClosed() = runBlocking {
        val network = HomeNetwork(Dispatchers.IO) { isClosed }
        for (host in listOf("192.168.1.20", "[fd00::20]", "box.local", "Box.LOCAL.")) assertTrue(network.isShutOff(host), host)
        for (host in listOf("203.0.113.7", "[2001:db8::1]")) assertFalse(network.isShutOff(host), host)
        assertEquals(listOf(true, true, false, false), listOf("nas.example", "both.example", "far.example", "gone.example").map { this@HomeNetworkTest.network.isShutOff(it) })
        isClosed = false
        assertFalse(network.isShutOff("192.168.1.20"))
        assertFalse(network.isShut)
    }

    @Test
    fun aServerOfTheHomeThatGivesNoAnswerIsSaidToBeKeptAwayFrom() {
        server.close()
        val failure = assertFailsWith<NetException.HomeNetworkClosed> { get("nas.example") }
        assertFalse("nas" in failure.message.orEmpty())
        assertEquals(RefreshFailure.UNREACHABLE, RefreshFailure.of(failure), "the user may allow it before it shows")
        assertTrue(waited in 1..4_000, "sooner than a stream is said to stall: $waited")
        assertFailsWith<NetException.Transport> { get("far.example") }
        isClosed = false
        assertFailsWith<NetException.Transport> { get("nas.example") }
    }

    /** As on a device that would let the app through without asking. */
    @Test
    fun aServerOfTheHomeThatAnswersIsReadAllTheSame() {
        server.enqueue(MockResponse(body = "#EXTM3U"))
        assertEquals("#EXTM3U", get("nas.example"))
        server.enqueue(MockResponse(code = 404))
        assertFailsWith<NetException.HttpStatus> { get("nas.example") }
    }

    @Test
    fun nothingIsLookedForWhileTheNetworkIsOpen() {
        isClosed = false
        server.enqueue(MockResponse(body = "#EXTM3U"))
        get("nas.example")
        assertEquals(emptyList(), looked)
    }
}
