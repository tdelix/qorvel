package io.github.zimbrel.qorvel.core.net

import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Url
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readByte
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import okio.BufferedSink
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

// Timeouts are enforced by OkHttp on real sockets: these tests run in real time (runBlocking),
// a virtual-time runTest would change nothing.
class NetClientTest {

    private val server = MockWebServer()

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() = server.close()

    @Test
    fun bodyIsStreamedBeforeTheServerHasSentItAll() = runBlocking<Unit> {
        val firstChunkConsumed = CountDownLatch(1)
        val serverWaitedInVain = AtomicBoolean(false)
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = 4L * MIB

            override fun writeTo(sink: BufferedSink) {
                sink.write(ByteArray(MIB))
                sink.flush()
                // A client that buffers the whole body never signals here.
                if (!firstChunkConsumed.await(10, TimeUnit.SECONDS)) serverWaitedInVain.set(true)
                repeat(3) { sink.write(ByteArray(MIB)) }
                sink.flush()
            }
        }).build())

        val total = client().get(server.url("/big.m3u").toString()) { channel ->
            val buffer = ByteArray(64 * 1024)
            var read = 0L
            while (true) {
                val n = channel.readAvailable(buffer)
                if (n < 0) break
                read += n
                if (read > 0) firstChunkConsumed.countDown()
            }
            read
        }

        assertEquals(4L * MIB, total)
        assertFalse(serverWaitedInVain.get(), "the client did not hand out bytes before the whole body arrived")
    }

    @Test
    fun silentServerFailsWithReadTimeoutWithinTheConfiguredDelay() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val client = client(readTimeout = 300.milliseconds)

        val elapsed = measure {
            assertFailsWith<NetException.ReadTimeout> { client.get(server.url("/").toString()) { it.toByteArray() } }
        }

        assertTrue(elapsed < 3.seconds, "took $elapsed")
    }

    @Test
    fun serverFallingSilentMidBodyFailsWithReadTimeout() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = 2L * MIB

            override fun writeTo(sink: BufferedSink) {
                sink.write(ByteArray(1024))
                sink.flush()
                Thread.sleep(5_000)
            }
        }).build())
        val client = client(readTimeout = 300.milliseconds)

        val failure = assertFailsWith<NetException.ReadTimeout> {
            client.get(server.url("/get.php?username=fictive-user&password=fictive-secret").toString()) { it.toByteArray() }
        }

        assertEquals(null, failure.cause)
    }

    @Test
    fun serverFallingSilentMidBodyFailsWithReadTimeoutForAConsumerReadingToTheEnd() = runBlocking<Unit> {
        // The consumer reads after the engine has closed the body on the timeout: readAvailable
        // used to answer -1, like a complete body, the timeout kept in closedCause only.
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = 2L * MIB

            override fun writeTo(sink: BufferedSink) {
                sink.write(ByteArray(1024))
                sink.flush()
                Thread.sleep(5_000)
            }
        }).build())
        val client = client(readTimeout = 300.milliseconds)

        val failure = assertFailsWith<NetException.ReadTimeout> {
            client.get(server.url("/get.php?username=fictive-user&password=fictive-secret").toString()) {
                delay(1.seconds)
                it.readToEnd()
            }
        }

        assertEquals(null, failure.cause)
    }

    @Test
    fun connectionCutMidBodyFailsWithTransportForAConsumerReadingToTheEnd() = runBlocking<Unit> {
        server.enqueue(cutMidBody(Buffer().writeUtf8("#EXTM3U\n#EXTINF:-1,Fictive one\nhttp://example.invalid/1.ts\n#EXTINF:-1,Fic")))

        val failure = assertFailsWith<NetException.Transport> {
            client().get(server.url("/get.php?username=fictive-user&password=fictive-secret").toString()) {
                delay(CUT_SEEN)
                it.readToEnd()
            }
        }

        assertFalse(failure.message.orEmpty().contains("fictive"), "message leaks the request: ${failure.message}")
        assertEquals(null, failure.cause)
    }

    @Test
    fun connectionCutMidBodyOfAGzFileFailsWithTransportForAConsumerReadingToTheEnd() = runBlocking<Unit> {
        server.enqueue(cutMidBody(gzip(SAMPLE)))

        assertFailsWith<NetException.Transport> {
            client().get(server.url("/guide.xml.gz").toString()) {
                delay(CUT_SEEN)
                it.readToEnd()
            }
        }
    }

    @Test
    fun completeBodyStillEndsNormallyForAConsumerReadingToTheEnd() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(Buffer().write(ByteArray(256 * 1024))).build())
        server.enqueue(MockResponse.Builder().body(gzip(SAMPLE)).build())

        assertEquals(256L * 1024, client().get(server.url("/list.m3u").toString()) { it.readToEnd() })
        assertEquals(SAMPLE.length.toLong(), client().get(server.url("/list.m3u.gz").toString()) { it.readToEnd() })
    }

    @Test
    fun refusedConnectionFailsWithTypedTransportFailureWithoutTheRequest() = runBlocking<Unit> {
        val closedPort = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

        val failure = assertFailsWith<NetException.Transport> {
            client().get("http://127.0.0.1:$closedPort/get.php?username=fictive-user&password=fictive-secret") {
                it.toByteArray()
            }
        }

        assertFalse(failure.message.orEmpty().contains("fictive"), "message leaks the request: ${failure.message}")
        assertEquals(null, failure.cause)
    }

    @Test
    fun malformedAddressFailsWithInvalidAddressWithoutTheRequest() = runBlocking<Unit> {
        val failure = assertFailsWith<NetException.InvalidAddress> {
            client().get("http://example.invalid:99999999/get.php?username=fictive-user&password=fictive-secret") {
                it.toByteArray()
            }
        }

        assertFalse(failure.message.orEmpty().contains("fictive"), "message leaks the request: ${failure.message}")
        assertEquals(null, failure.cause)
    }

    @Test
    fun consumerOwnFailureReachesTheCallerUnchanged() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(SAMPLE).build())
        val parserFailure = java.io.EOFException("truncated playlist")

        val failure = assertFailsWith<java.io.EOFException> {
            client().get(server.url("/list.m3u").toString()) { throw parserFailure }
        }

        assertSame(parserFailure, failure)
    }

    @Test
    fun unreachableServerFailsWithConnectTimeoutWithinTheConfiguredDelay() = runBlocking<Unit> {
        // A listening socket that never accepts: once its backlog is full, the kernel drops new SYNs.
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            val fillers = List(8) { runCatching { Socket().apply { connect(listener.localSocketAddress, 200) } }.getOrNull() }
            try {
                val client = client(connectTimeout = 300.milliseconds)
                val elapsed = measure {
                    assertFailsWith<NetException.ConnectTimeout> {
                        client.get("http://127.0.0.1:${listener.localPort}/") { it.toByteArray() }
                    }
                }
                assertTrue(elapsed < 3.seconds, "took $elapsed")
            } finally {
                fillers.forEach { it?.close() }
            }
        }
    }

    @Test
    fun defaultUserAgentCarriesTheAppVersion() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body("ok").build())

        client(appVersion = "1.2.3").get(server.url("/").toString()) { it.toByteArray() }

        assertEquals(listOf("QorveL/1.2.3"), server.takeRequest().headers.values("User-Agent"))
    }

    @Test
    fun requestUserAgentReplacesTheDefaultOne() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body("ok").build())

        client().get(server.url("/").toString(), userAgent = "Custom/9") { it.toByteArray() }

        assertEquals(listOf("Custom/9"), server.takeRequest().headers.values("User-Agent"))
    }

    @Test
    fun permanentThenTemporaryRedirectsAreFollowed() = runBlocking<Unit> {
        server.enqueue(redirect(301, server.url("/second").toString()))
        server.enqueue(redirect(302, server.url("/final").toString()))
        server.enqueue(MockResponse.Builder().body("final body").build())

        val body = client().get(server.url("/first").toString()) { it.toByteArray().decodeToString() }

        assertEquals("final body", body)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun redirectFromHttpToHttpsOfTheSameHostIsFollowedWithItsHeaders() = runBlocking<Unit> {
        val upgrade = RedirectingInterceptor.upgradingToHttps(server)
        server.enqueue(MockResponse.Builder().body("secure body").build())

        // Port 80 to 443 of the same host: the cookie stays on that host, no permission needed.
        val body = client(upgrade).get("http://portal.example/list", headers = mapOf("Cookie" to "mac=fictive-mac")) {
            it.toByteArray().decodeToString()
        }

        assertEquals("secure body", body)
        assertEquals(listOf("http://portal.example/list", "https://portal.example/list"), upgrade.seen.map { it.toString() })
        assertEquals("mac=fictive-mac", server.takeRequest().headers["Cookie"])
    }

    @Test
    fun redirectFromHttpOnAnotherPortToHttpsIsRefused() = runBlocking<Unit> {
        val upgrade = RedirectingInterceptor(server) { url ->
            if (url.scheme == "http") "https://portal.example/list" else null
        }

        assertFailsWith<NetException.CrossHostRedirect> {
            client(upgrade).get("http://portal.example:8080/list", headers = mapOf("Cookie" to "mac=fictive-mac")) { it.toByteArray() }
        }

        assertEquals(1, upgrade.seen.size)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun redirectFromHttpsToHttpOfTheSameHostIsNotFollowed() = runBlocking<Unit> {
        val downgrade = RedirectingInterceptor(server) { url ->
            if (url.scheme == "https") "http://portal.example/list" else null
        }

        val failure = assertFailsWith<NetException.HttpStatus> {
            client(downgrade).get("https://portal.example/list", allowCrossHostRedirects = true) { it.toByteArray() }
        }

        assertEquals(302, failure.code)
        assertEquals(1, downgrade.seen.size)
        assertEquals(0, server.requestCount)
    }

    // --- asked again only if changed

    private suspend fun NetClient.text(url: String, known: Validators = Validators.NONE) =
        getAsSentIfChanged(url, known, allowCrossHostRedirects = true) { body, _ -> body.toByteArray().decodeToString() }

    private fun versioned(etag: String? = "\"v1\"", lastModified: String? = DATE) = MockResponse.Builder().body("content")
        .apply { etag?.let { addHeader("ETag", it) } }.apply { lastModified?.let { addHeader("Last-Modified", it) } }.build()

    @Test
    fun aBodyComesWithWhatItsServerSaysOfIt() = runBlocking<Unit> {
        val url = server.url("/list").toString()
        val expected = listOf(Validators("\"v1\"", DATE), Validators("W/\"v1\"", null), Validators(null, DATE), Validators.NONE)
        expected.forEach { server.enqueue(versioned(it.etag, it.lastModified)) }

        expected.forEach {
            val fetched = client().text(url)!!
            assertEquals("content", fetched.value)
            assertEquals(it, fetched.validators)
        }

        assertEquals(null, server.takeRequest().headers["If-None-Match"])
    }

    @Test
    fun aServerToldWhatIsKnownMayAnswerThatNothingChanged() = runBlocking<Unit> {
        val url = server.url("/list").toString()
        val unchanged = MockResponse(code = 304)
        repeat(2) { server.enqueue(unchanged) }
        server.enqueue(versioned(etag = "\"v2\""))

        assertEquals(null, client().text(url, Validators("\"v1\"", DATE)))
        server.takeRequest().headers.let { assertEquals("\"v1\"" to DATE, it["If-None-Match"] to it["If-Modified-Since"]) }
        assertEquals(null, client().text(url, Validators(null, DATE)))
        server.takeRequest().headers.let { assertEquals(null to DATE, it["If-None-Match"] to it["If-Modified-Since"]) }
        assertEquals(Validators("\"v2\"", DATE), client().text(url, Validators("\"v1\"", DATE))!!.validators)
    }

    @Test
    fun nothingChangedIsAFailureOfAServerThatWasNotAsked() = runBlocking<Unit> {
        val url = server.url("/list").toString()
        repeat(2) { server.enqueue(MockResponse(code = 304)) }

        assertEquals(304, assertFailsWith<NetException.HttpStatus> { client().text(url) }.code)
        assertEquals(304, assertFailsWith<NetException.HttpStatus> { client().get(url) { it.toByteArray() } }.code)
    }

    /** What was said of one file says nothing of another, and the address may lead elsewhere each time. */
    @Test
    fun nothingIsKnownOfWhatARedirectLeadsTo() = runBlocking<Unit> {
        val port = server.port
        for (target in listOf("/other", "http://${otherHostThan(server.hostName)}:$port/other")) {
            server.enqueue(redirect(302, target))
            server.enqueue(versioned())

            val fetched = client().text(server.url("/list").toString(), Validators("\"v1\"", DATE))!!

            assertEquals("content", fetched.value)
            assertEquals(Validators.NONE, fetched.validators)
            assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
            server.takeRequest().headers.let { assertEquals(null to null, it["If-None-Match"] to it["If-Modified-Since"]) }
        }
    }

    @Test
    fun theHttpsFormOfAnAddressIsTheSameFile() = runBlocking<Unit> {
        server.enqueue(versioned())
        server.enqueue(MockResponse(code = 304))
        val client = client(RedirectingInterceptor.upgradingToHttps(server))

        val known = client.text("http://portal.example/list?a=1")!!.validators
        assertEquals(Validators("\"v1\"", DATE), known)
        assertEquals(null, client.text("http://portal.example/list?a=1", known))

        server.enqueue(versioned())
        val moved = RedirectingInterceptor(server) { url -> if (url.scheme == "http") "https://portal.example/list?a=2" else null }
        assertEquals(Validators.NONE, client(moved).text("http://portal.example/list?a=1", known)!!.validators)
    }

    /** A request refuses such a value, and its refusal quotes it. */
    @Test
    fun whatCannotBeSentBackIsNotKept() = runBlocking<Unit> {
        server.enqueue(
            MockResponse.Builder().body("content").addHeader("Last-Modified", "x".repeat(2_000))
                .headers(Headers.Builder().addUnsafeNonAscii("ETag", "\"été\"").add("Content-Length", "7").build()).build(),
        )
        server.enqueue(versioned(etag = "\"${"x".repeat(2_000)}\"", lastModified = ""))

        repeat(2) { assertEquals(Validators.NONE, client().text(server.url("/list").toString())!!.validators) }
    }

    @Test
    fun httpsUpgradeIsPort80To443OfTheSameHostOnly() {
        assertTrue(Url("https://portal.example/a").isHttpsUpgradeOf(Url("http://Portal.example:80/a")))
        assertFalse(Url("https://portal.example:8443/a").isHttpsUpgradeOf(Url("http://portal.example/a")))
        assertFalse(Url("https://portal.example/a").isHttpsUpgradeOf(Url("http://portal.example:8080/a")))
        assertFalse(Url("https://cdn.example/a").isHttpsUpgradeOf(Url("http://portal.example/a")))
        assertFalse(Url("http://portal.example/a").isHttpsUpgradeOf(Url("https://portal.example/a")))
    }

    @Test
    fun redirectLoopFailsWithTooManyRedirects() = runBlocking<Unit> {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = redirect(302, server.url("/loop").toString())
        }

        assertFailsWith<NetException.TooManyRedirects> {
            client().get(server.url("/loop").toString()) { it.toByteArray() }
        }
    }

    @Test
    fun redirectToAnotherHostIsRefusedBeforeAnyRequestReachesIt() = runBlocking<Unit> {
        MockWebServer().use { other ->
            other.start()
            // Same machine, another host name: the client must not send the headers there.
            val elsewhere = other.url("/stolen").newBuilder().host(otherHostThan(other.url("/").host)).build()
            server.enqueue(redirect(302, elsewhere.toString()))

            val failure = assertFailsWith<NetException.CrossHostRedirect> {
                client().get(server.url("/list").toString(), headers = mapOf("Cookie" to "mac=fictive-mac")) { it.toByteArray() }
            }

            assertEquals(0, other.requestCount)
            assertFalse(failure.message.orEmpty().contains("stolen"), "message quotes the address: ${failure.message}")
            assertEquals(null, failure.cause)
        }
    }

    @Test
    fun redirectToAnotherPortOfTheSameHostIsRefusedBeforeAnyRequestReachesIt() = runBlocking<Unit> {
        MockWebServer().use { other ->
            other.start()
            // Same host name, another port: another origin, the cookie must not go there.
            val elsewhere = other.url("/stolen").newBuilder().host(server.url("/").host).build()
            server.enqueue(redirect(302, elsewhere.toString()))

            assertFailsWith<NetException.CrossHostRedirect> {
                client().get(server.url("/list").toString(), headers = mapOf("Cookie" to "mac=fictive-mac")) { it.toByteArray() }
            }

            assertEquals(0, other.requestCount)
        }
    }

    @Test
    fun sameOriginComparesSchemeHostAndEffectivePort() {
        assertTrue(Url("http://Portal.example/a").sameOrigin(Url("http://portal.example:80/b")))
        assertTrue(Url("https://portal.example/a").sameOrigin(Url("https://portal.example:443/b")))
        assertFalse(Url("http://portal.example/a").sameOrigin(Url("http://portal.example:8080/a")))
        assertFalse(Url("http://portal.example/a").sameOrigin(Url("https://portal.example/a")))
        assertFalse(Url("http://portal.example/a").sameOrigin(Url("http://other.example/a")))
    }

    @Test
    fun anAbsoluteLocationNeverKeepsTheCurrentUserinfo() {
        val current = Url("http://fictive-user:fictive-pass@portal.example/get.php")

        val sameHost = redirectTarget(current, "http://portal.example/moved")
        val otherHost = redirectTarget(current, "https://cdn.example/list.m3u")
        val schemeRelative = redirectTarget(current, "//cdn.example/list.m3u")

        listOf(sameHost, otherHost, schemeRelative).forEach {
            assertEquals(null, it.user, "user kept in $it")
            assertEquals(null, it.password, "password kept in $it")
        }
        assertEquals("cdn.example", schemeRelative.host)
        assertEquals("fictive-user", redirectTarget(current, "/moved").user, "a relative location stays on the same origin")
    }

    @Test
    fun anAbsoluteLocationCarryingItsOwnUserinfoKeepsIt() {
        val next = redirectTarget(Url("http://a:b@portal.example/x"), "http://c:d@cdn.example/y")

        assertEquals("c", next.user)
        assertEquals("d", next.password)
    }

    @Test
    fun redirectToAnotherHostIsFollowedWhenAllowedWithTheUserAgent() = runBlocking<Unit> {
        MockWebServer().use { other ->
            other.enqueue(MockResponse.Builder().body("asset").build())
            other.start()
            val elsewhere = other.url("/asset").newBuilder().host(otherHostThan(other.url("/").host)).build()
            server.enqueue(redirect(302, elsewhere.toString()))

            val body = client(appVersion = "2.0").get(server.url("/download").toString(), allowCrossHostRedirects = true) {
                it.toByteArray().decodeToString()
            }

            assertEquals("asset", body)
            assertEquals("QorveL/2.0", other.takeRequest().headers["User-Agent"])
        }
    }

    @Test
    fun crossHostRedirectsWithRequestHeadersAreRefusedBeforeAnyRequest() = runBlocking<Unit> {
        assertFailsWith<IllegalArgumentException> {
            client().get(server.url("/download").toString(), headers = mapOf("Accept" to "x"), allowCrossHostRedirects = true) {
                it.toByteArray()
            }
        }

        assertEquals(0, server.requestCount)
    }

    @Test
    fun allowedCrossHostRedirectFromHttpsToHttpIsNotFollowed() = runBlocking<Unit> {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        MockWebServer().use { https ->
            https.useHttps(serverCerts.sslSocketFactory())
            https.start()
            // The plain server, under another host than the https one.
            val elsewhere = server.url("/asset").newBuilder().host(otherHostThan(https.url("/").host)).build()
            https.enqueue(redirect(302, elsewhere.toString()))
            val okHttp = OkHttpClient.Builder()
                .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
                .build()
            val client = NetClient(okHttp, NetConfig("1.0"), Dispatchers.IO)

            val failure = assertFailsWith<NetException.HttpStatus> {
                client.get(https.url("/download").toString(), allowCrossHostRedirects = true) { it.toByteArray() }
            }

            assertEquals(302, failure.code)
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun redirectWithinTheSameHostKeepsTheRequestHeaders() = runBlocking<Unit> {
        server.enqueue(redirect(302, "/moved"))
        server.enqueue(MockResponse.Builder().body("moved body").build())

        val body = client().get(server.url("/list").toString(), headers = mapOf("Cookie" to "mac=fictive-mac")) {
            it.toByteArray().decodeToString()
        }

        assertEquals("moved body", body)
        server.takeRequest()
        val followed = server.takeRequest()
        assertEquals("/moved", followed.url.encodedPath)
        assertEquals("mac=fictive-mac", followed.headers["Cookie"])
    }

    @Test
    fun redirectTakesTheQueryOfTheLocationOnly() = runBlocking<Unit> {
        server.enqueue(redirect(302, "/moved?token=fictive-token"))
        server.enqueue(redirect(302, "/final"))
        server.enqueue(MockResponse.Builder().body("final body").build())

        val body = client().get(server.url("/get.php?username=fictive-user&password=fictive-pass").toString()) {
            it.toByteArray().decodeToString()
        }

        assertEquals("final body", body)
        server.takeRequest()
        // RFC 3986 § 5.2.2: a reference's own query replaces the base's; a reference without one has none.
        assertEquals("token=fictive-token", server.takeRequest().url.encodedQuery)
        assertEquals(null, server.takeRequest().url.encodedQuery)
    }

    @Test
    fun aFragmentOnlyRedirectKeepsTheQuery() = runBlocking<Unit> {
        server.enqueue(redirect(302, "#part"))
        server.enqueue(MockResponse.Builder().body("same body").build())

        client().get(server.url("/list?page=2").toString()) { it.toByteArray() }

        server.takeRequest()
        assertEquals("page=2", server.takeRequest().url.encodedQuery)
    }

    @Test
    fun gzipContentEncodingIsDecoded() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().addHeader("Content-Encoding", "gzip").body(gzip(SAMPLE)).build())

        assertEquals(SAMPLE, client().get(server.url("/list.m3u").toString()) { it.text() })
    }

    @Test
    fun gzFileWithoutContentEncodingIsDecoded() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(gzip(SAMPLE)).build())

        assertEquals(SAMPLE, client().get(server.url("/guide.xml.gz").toString()) { it.text() })
    }

    @Test
    fun gzFileWithGzipContentEncodingIsDecodedOnlyOnce() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().addHeader("Content-Encoding", "gzip").body(gzip(SAMPLE)).build())

        assertEquals(SAMPLE, client().get(server.url("/guide.xml.gz").toString()) { it.text() })
    }

    @Test
    fun consumerStoppingEarlyOnAGzFileReturnsWithoutWaitingForTheDecoder() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(gzip("#EXTM3U\n".repeat(MIB))).build())

        val first = withTimeout(5.seconds) {
            client().get(server.url("/list.m3u.gz").toString()) { it.readByte() }
        }

        assertEquals('#'.code.toByte(), first)
    }

    @Test
    fun consumerStoppingEarlyOnAStalledGzFileReturnsBeforeTheReadTimeout() = runBlocking<Unit> {
        val head = gzip("#EXTM3U\n".repeat(MIB)).readByteArray(4096)
        val endOfTest = CountDownLatch(1)
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = 2L * MIB

            override fun writeTo(sink: BufferedSink) {
                sink.write(head)
                sink.flush()
                endOfTest.await(10, TimeUnit.SECONDS)
            }
        }).build())
        val client = client(readTimeout = 8.seconds)

        val elapsed = try {
            measure { client.get(server.url("/list.m3u.gz").toString()) { it.readByte() } }
        } finally {
            endOfTest.countDown()
        }

        assertTrue(elapsed < 4.seconds, "took $elapsed")
    }

    @Test
    fun clientErrorStatusFailsWithItsCode() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().code(404).build())

        val failure = assertFailsWith<NetException.HttpStatus> {
            client().get(server.url("/").toString()) { it.toByteArray() }
        }

        assertEquals(404, failure.code)
    }

    @Test
    fun serverErrorStatusFailsWithItsCodeAndNoRequestInItsMessage() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().code(503).build())
        val address = server.url("/get.php?username=fictive-user&password=fictive-secret").toString()

        val failure = assertFailsWith<NetException.HttpStatus> { client().get(address) { it.toByteArray() } }

        assertEquals(503, failure.code)
        assertFalse(failure.message.orEmpty().contains("fictive"), "message leaks the request: ${failure.message}")
        assertEquals(null, failure.cause)
    }

    @Test
    fun bodyIsConsumedOnTheInjectedIoContext() {
        val io = Executors.newSingleThreadExecutor { Thread(it, "fictive-io") }.asCoroutineDispatcher()
        io.use {
            server.enqueue(MockResponse.Builder().body(SAMPLE).build())

            // The caller stands for the main thread: the read must leave it.
            val thread = runBlocking {
                client(ioContext = io).get(server.url("/list.m3u").toString()) {
                    it.toByteArray()
                    Thread.currentThread().name
                }
            }

            // Coroutine debug mode suffixes the thread name with the coroutine's.
            assertTrue(thread.startsWith("fictive-io"), "consumed on $thread")
        }
    }

    @Test
    fun tricklingServerFailsWithRequestTimeoutWithinTheConfiguredDelay() = runBlocking<Unit> {
        // One byte every 100 ms never trips the read timeout: only the whole-request limit stops it.
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = 1024L

            override fun writeTo(sink: BufferedSink) {
                repeat(1024) {
                    sink.writeByte('#'.code)
                    sink.flush()
                    Thread.sleep(100)
                }
            }
        }).build())
        val client = client(readTimeout = 5.seconds, requestTimeout = 500.milliseconds)

        val elapsed = measure {
            val failure = assertFailsWith<NetException.RequestTimeout> {
                client.get(server.url("/get.php?username=fictive-user&password=fictive-secret").toString()) { it.toByteArray() }
            }
            assertFalse(failure.message.orEmpty().contains("fictive"), "message leaks the request: ${failure.message}")
            assertEquals(null, failure.cause)
        }

        assertTrue(elapsed < 4.seconds, "took $elapsed")
    }

    @Test
    fun callerCancellationStaysACancellation() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())

        // Only a cancellation from the client itself (closed) becomes a NetException.
        assertFailsWith<TimeoutCancellationException> {
            withTimeout(300.milliseconds) { client().get(server.url("/").toString()) { it.toByteArray() } }
        }
    }

    @Test
    fun callerCancellationWhileTheConsumerReadsStaysACancellation() = runBlocking<Unit> {
        val endOfTest = CountDownLatch(1)
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = 2L * MIB

            override fun writeTo(sink: BufferedSink) {
                sink.write(ByteArray(1024))
                sink.flush()
                endOfTest.await(10, TimeUnit.SECONDS)
            }
        }).build())

        // The engine may fail the pending read with an I/O error before the coroutine sees the cancellation.
        try {
            assertFailsWith<TimeoutCancellationException> {
                withTimeout(500.milliseconds) { client().get(server.url("/list.m3u").toString()) { it.toByteArray() } }
            }
        } finally {
            endOfTest.countDown()
        }
    }

    @Test
    fun consumerOwnCancellationReachesTheCallerUnchanged() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(SAMPLE).build())

        // A timeout of the consumer's own (withTimeout around a slow step) is not a client failure.
        assertFailsWith<TimeoutCancellationException> {
            client().get(server.url("/list.m3u").toString()) { withTimeout(1.milliseconds) { delay(1.seconds) } }
        }
    }

    @Test
    fun ioContextCarryingAJobIsRefused() {
        // A Job in ioContext would detach requests from the caller's cancellation.
        assertFailsWith<IllegalArgumentException> { client(ioContext = Dispatchers.IO + Job()) }
    }

    @Test
    fun closingTheClientLeavesTheSharedOkHttpUsable() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body("first").build())
        server.enqueue(MockResponse.Builder().body("second").build())
        val okHttp = OkHttpClient()
        val config = NetConfig(appVersion = "1.0")

        NetClient(okHttp, config, Dispatchers.IO).use { closed ->
            closed.get(server.url("/").toString()) { it.toByteArray() }
        }
        val body = NetClient(okHttp, config, Dispatchers.IO).use { fresh ->
            fresh.get(server.url("/").toString()) { it.toByteArray().decodeToString() }
        }

        assertEquals("second", body)
    }

    @Test
    fun requestOnAClosedClientFailsWithoutTheRequest() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(SAMPLE).build())
        val client = client()
        client.close()

        val failure = assertFailsWith<NetException> {
            client.get(server.url("/get.php?username=fictive-user&password=fictive-secret").toString()) { it.toByteArray() }
        }

        assertFalse(failure.message.orEmpty().contains("fictive"), "message leaks the request: ${failure.message}")
        assertEquals(null, failure.cause)
    }

    @Test
    fun unmappedEngineFailureBecomesTypedFailureWithoutTheRequest() = runBlocking<Unit> {
        val engine = FailingEngine { url -> IllegalStateException("engine gave up on $url") }

        val failure = NetClient(engine, NetConfig(appVersion = "1.0"), Dispatchers.IO).use { client ->
            assertFailsWith<NetException.Unexpected> {
                client.get("http://example.invalid/get.php?username=fictive-user&password=fictive-secret") { it.toByteArray() }
            }
        }

        assertEquals("IllegalStateException", failure.kind)
        assertFalse(failure.message.orEmpty().contains("fictive"), "message leaks the request: ${failure.message}")
        assertEquals(null, failure.cause)
    }

    /** Granted while both places of the server are taken, refused before one is free: it never leaves, and the server is not at fault. */
    @Test
    fun whatIsNoLongerAllowedOnceItsTurnComesIsNotSent() = runBlocking<Unit> {
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == "/held") release.await(10, TimeUnit.SECONDS)
                return MockResponse(body = "answer")
            }
        }
        val pacer = HostPacer()
        val client = NetClient(OkHttpClient(), NetConfig("1.0"), Dispatchers.IO, pacer = pacer)
        var isAllowed = true
        suspend fun asked() = askedOnlyIf({ isAllowed }) { client.get(server.url("/asked").toString(), kind = RequestKind.OPTIONAL) { it.text() } }

        val held = List(2) { launch(start = CoroutineStart.UNDISPATCHED) { client.get(server.url("/held").toString()) { it.text() } } }
        // Started up to its wait for a place.
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { runCatching { asked() } }
        isAllowed = false
        release.countDown()

        assertIs<NetException.Withheld>(waiting.await().exceptionOrNull())
        held.joinAll()
        assertEquals(2, server.requestCount)
        assertFalse(pacer.resting(server.hostName, server.port), "nothing was refused by the server")
        isAllowed = true
        assertEquals("answer", asked())
    }

    @Test
    fun aRedirectIsNotFollowedOnceNoLongerAllowed() = runBlocking<Unit> {
        var isAllowed = true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = redirect(302, "/next").also { isAllowed = false }
        }
        assertFailsWith<NetException.Withheld> { askedOnlyIf({ isAllowed }) { client().get(server.url("/").toString()) { it.text() } } }
        assertEquals(1, server.requestCount)
    }

    /** An engine whose every call fails with [failure], whose message quotes the request address. */
    private class FailingEngine(private val failure: (String) -> Throwable) : HttpClientEngineBase("fictive-failing") {
        override val config = HttpClientEngineConfig()
        override val supportedCapabilities = setOf(HttpTimeoutCapability)

        @InternalAPI
        override suspend fun execute(data: HttpRequestData): HttpResponseData = throw failure(data.url.toString())
    }

    private fun client(interceptor: RedirectingInterceptor) =
        NetClient(OkHttpClient.Builder().addInterceptor(interceptor).build(), NetConfig("1.0"), Dispatchers.IO)

    private fun client(
        appVersion: String = "1.0",
        connectTimeout: Duration = 5.seconds,
        readTimeout: Duration = 5.seconds,
        requestTimeout: Duration = 60.seconds,
        ioContext: CoroutineContext = Dispatchers.IO,
    ) = NetClient(OkHttpClient(), NetConfig(appVersion, connectTimeout, readTimeout, requestTimeout), ioContext)

    // "localhost" and its loopback address name the same server under two hosts.
    private fun otherHostThan(host: String) = if (host == "localhost") "127.0.0.1" else "localhost"

    private fun redirect(code: Int, location: String) =
        MockResponse.Builder().code(code).addHeader("Location", location).build()

    private inline fun measure(block: () -> Unit): Duration {
        val mark = TimeSource.Monotonic.markNow()
        block()
        return mark.elapsedNow()
    }

    // Reads like a streaming parser does: until readAvailable reports the end, never looking at closedCause.
    private suspend fun ByteReadChannel.readToEnd(): Long {
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = readAvailable(buffer)
            if (n < 0) return total
            total += n
        }
    }

    // The server sends part of the body then shuts the connection, its Content-Length promising more.
    private fun cutMidBody(sent: Buffer) = MockResponse.Builder().body(object : MockResponseBody {
        override val contentLength = sent.size * 2

        override fun writeTo(sink: BufferedSink) {
            sink.writeAll(sent)
            sink.flush()
        }
    }).onResponseEnd(SocketEffect.ShutdownConnection).build()

    private suspend fun ByteReadChannel.text() = toByteArray().decodeToString()

    private fun gzip(text: String): Buffer {
        val bytes = java.io.ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(text.encodeToByteArray()) }
        return Buffer().write(bytes.toByteArray())
    }

    private companion object {
        const val DATE = "Sat, 12 Dec 2026 09:00:00 GMT"
        const val MIB = 1024 * 1024

        // Long enough for the engine to have closed a cut body before the consumer's first read:
        // the closed channel then reads as finished, the case the client must not let through.
        val CUT_SEEN = 300.milliseconds
        const val SAMPLE = "#EXTM3U\n#EXTINF:-1,Fictive channel\nhttp://example.invalid/1.ts\n"
    }
}
