package io.github.zimbrel.qorvel.tv.player.relay

import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What libVLC plays comes through the app's own network, whatever the stream: this test asks the relay as libVLC does. */
class StreamRelayTest {
    private val streams = LocalStreamServer()
    private val gate = StreamGate()
    private val okHttp = OkHttpClient()
    private val relay = StreamRelay(okHttp, "QorveL-test/0", gate, retryStep = 20.milliseconds)
    private val received = AtomicLong()
    private val failures = CopyOnWriteArrayList<PlaybackState.Failed>()

    @After
    fun tearDown() {
        relay.close()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
    }

    /** Bytes are on their way to the player at the very moment the stream is left: once it takes them, it is not told that the stream ends either. */
    @Test
    fun aStreamLeftWhileItsBytesAreGivenDoesNotEndForThePlayerYet() {
        withServer({ MockResponse.Builder().body(Buffer().write(ByteArray(32 * 1024 * 1024))).build() }) { server ->
            StreamRelay(okHttp, "QorveL-test/0", gate, writingTimeout = 5.seconds).use { patient ->
                val address = checkNotNull(patient.serve(PlaybackItem(server.at("/1.mkv")), gate.ticket(), received) { failures += it })
                Player(address).use { player ->
                    var before = -1L
                    await("bytes that wait for the player") { (received.get() > 0 && received.get() == before).also { before = received.get(); Thread.sleep(200) } }
                    val left = patient.leave()
                    assertTrue("told that the stream ends", player.readOn())
                    gate.awaitClosed()
                    left.close()
                    assertFalse("open once the player has stopped", player.readOn())
                }
            }
        }
    }

    private fun serve(item: PlaybackItem): String = checkNotNull(relay.serve(item, gate.ticket(), received) { failures += it })

    private fun connect(address: String, range: String? = null) = (URL(address).openConnection() as HttpURLConnection).apply {
        readTimeout = TIMEOUT_MS.toInt()
        if (range != null) setRequestProperty("Range", range)
    }

    private fun read(address: String): ByteArray = connect(address).inputStream.use { it.readBytes() }

    /** What a player that finds nothing there gets. */
    private fun statusOf(address: String): Int = connect(address).responseCode

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        while (!condition()) {
            if (System.nanoTime() > deadline) throw AssertionError("never: $what")
            Thread.sleep(5)
        }
    }

    private fun <T> withServer(answer: (RecordedRequest) -> MockResponse, use: (MockWebServer) -> T): T = MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request)
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        use(server)
    }

    private fun MockWebServer.at(path: String) = "http://127.0.0.1:$port$path"

    /** An https stream: the handshake is the relay's, made with the anchors of the client it was given and no other. */
    @Test
    fun anHttpsStreamIsReadWithTheAnchorsOfTheClientTheRelayHas() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val server = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trusting = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val body = ByteArray(2048) { it.toByte() }
        MockWebServer().use { https ->
            https.useHttps(server.sslSocketFactory())
            https.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(Buffer().write(body)).build()
            }
            https.start(InetAddress.getByName("127.0.0.1"), 0)
            val address = "https://localhost:${https.port}/live.ts"
            val client = OkHttpClient.Builder().sslSocketFactory(trusting.sslSocketFactory(), trusting.trustManager).build()
            StreamRelay(client, "QorveL-test/0", gate, retryStep = 20.milliseconds).use { trusted ->
                val local = checkNotNull(trusted.serve(PlaybackItem(address), gate.ticket(), received) { failures += it })
                assertTrue(local, local.startsWith("http://127.0.0.1:"))
                assertArrayEquals(body, read(local))
                assertEquals(emptyList<PlaybackState.Failed>(), failures)
            }
            client.dispatcher.executorService.shutdown()
            // The same address through a client that does not know the issuer: nothing is given, and the failure is a network one.
            val unknown = serve(PlaybackItem(address))
            assertEquals(502, statusOf(unknown))
            await("the failure") { failures.isNotEmpty() }
            assertEquals(listOf(PlaybackState.Failed(PlaybackError.NETWORK)), failures)
        }
    }

    @Test
    fun aStreamComesWholeAndIsCounted() {
        val address = serve(streams.playable)
        assertTrue(address, address.startsWith("http://127.0.0.1:"))
        val bytes = read(address)
        assertArrayEquals(read(streams.playable.url), bytes)
        assertEquals(bytes.size.toLong(), received.get())
        assertEquals("QorveL-test/0", streams.requests.first().headers["User-Agent"])
        assertEquals(emptyList<PlaybackState.Failed>(), failures)
    }

    @Test
    fun theServerAStreamIsRedirectedToIsOneOfTheStream() {
        withServer({ MockResponse(code = 302, headers = headersOf("Location", streams.playable.url)) }) { panel ->
            read(serve(PlaybackItem("http://localhost:${panel.port}/live.ts")))
        }
        assertTrue("the panel", gate.pacer.isStreaming("localhost"))
        assertTrue("the server it sent the stream to", gate.pacer.isStreaming(streams.playable.url.toHttpUrl().host))
    }

    @Test
    fun aStreamIsNotAskedForWhileOneOfThePlayBeforeIsOpen() {
        val before = gate.ticket()
        gate.enter(before)
        val address = serve(streams.playable)
        val bytes = AtomicLong()
        val reader = thread { bytes.set(read(address).size.toLong()) }
        reader.join(300)
        assertEquals("beside another stream", 0, streams.requests.size)
        gate.leave(before)
        reader.join(TIMEOUT_MS)
        assertEquals(1, streams.requests.size)
        assertTrue("read once its turn came", bytes.get() > 0)
    }

    /** libVLC may write in the log of the device the address it opens. */
    @Test
    fun theLocalAddressTellsNothingOfTheStream() {
        val address = serve(PlaybackItem("http://127.0.0.1:1/live/fake-user/fake-password/12.ts?token=fake-token"))
        listOf("fake-user", "fake-password", "token", "live").forEach { assertFalse(address, it in address) }
        assertTrue("the kind of stream stays: $address", address.endsWith(".ts"))
    }

    @Test
    fun aPlaylistAndAllItNamesComeThroughTheRelay() {
        val playlist = String(read(serve(PlaybackItem(streams.url(TestStreams.hlsMuxed.path)))))
        val variant = playlist.lines().single { it.isNotEmpty() && !it.startsWith("#") }
        val segments = String(read(variant)).lines().filter { it.isNotEmpty() && !it.startsWith("#") }
        assertEquals(TestStreams.HLS_SEGMENTS, segments.size)
        assertTrue(read(segments.last()).isNotEmpty())
        assertEquals("the same place each time it is asked, as the player tells by it what it has", segments, String(read(variant)).lines().filter { it.isNotEmpty() && !it.startsWith("#") })
        val asked = streams.requests.map { it.url.encodedPath }
        assertTrue("$asked", asked.last { "segment" in it }.endsWith("segment${TestStreams.HLS_SEGMENTS - 1}.ts"))
        streams.requests.forEach { assertEquals(listOf("QorveL-test/0"), it.headers.values("User-Agent")) }
    }

    @Test
    fun thePrivateHeadersOfAChannelStayInItsOrigin() {
        val item = PlaybackItem("", mapOf("user-agent" to "ChannelAgent/1.0", "Referer" to "http://referer.test/", "Cookie" to "session=fake-token"))
        withServer({ if (it.url.encodedPath == "/index.m3u8") MockResponse(code = 302, headers = headersOf("Location", streams.url(TestStreams.hlsMuxed.path))) else MockResponse(code = 404) }) { panel ->
            val playlist = String(read(serve(PlaybackItem(panel.at("/index.m3u8"), item.headers))))
            read(playlist.lines().single { it.isNotEmpty() && !it.startsWith("#") })
            assertEquals("session=fake-token", panel.takeRequest().headers["Cookie"])
        }
        assertEquals(2, streams.requests.size)
        streams.requests.forEach {
            assertNull(it.headers["Cookie"])
            assertEquals("ChannelAgent/1.0" to "http://referer.test/", it.headers["User-Agent"] to it.headers["Referer"])
        }
    }

    @Test
    fun aStatusFailsTheStreamAndIsAskedOnce() {
        for ((status, error) in listOf(403 to PlaybackError.LIMIT_REACHED, 509 to PlaybackError.LIMIT_REACHED, 404 to PlaybackError.NETWORK, 500 to PlaybackError.NETWORK)) {
            failures.clear()
            withServer({ MockResponse(code = status) }) { server ->
                val address = serve(PlaybackItem(server.at("/1.ts")))
                assertNotEquals(200, statusOf(address))
                assertTrue("asked again before the stream is left", runCatching { statusOf(address) }.getOrDefault(0) != 200)
                assertEquals(listOf(PlaybackState.Failed(error, status)), failures)
                assertEquals(1, server.requestCount)
                assertEquals("$status", status != 404, runBlocking { gate.pacer.resting("127.0.0.1", server.port) })
            }
        }
    }

    @Test
    fun anUnreachableServerIsAskedThreeTimesThenTheStreamFails() {
        val asked = AtomicLong()
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) {
                try {
                    while (true) server.accept().use { asked.incrementAndGet() }
                } catch (_: IOException) {
                    // Closed.
                }
            }
            assertNotEquals(200, statusOf(serve(PlaybackItem("http://127.0.0.1:${server.localPort}/1.ts"))))
            assertEquals(listOf(PlaybackState.Failed(PlaybackError.NETWORK)), failures)
            assertEquals(3L, asked.get())
        }
    }

    /** Asked again, a recording would start over. */
    @Test
    fun aStreamCutShortFailsAndIsNotAskedAgain() {
        val body = "x".repeat(10_000)
        withServer({ MockResponse.Builder().body(body).onResponseBody(mockwebserver3.SocketEffect.CloseSocket()).build() }) { server ->
            val address = serve(PlaybackItem(server.at("/1.ts"), isRecording = true))
            runCatching { read(address) }
            await("the failure") { failures.isNotEmpty() }
            assertEquals(listOf(PlaybackState.Failed(PlaybackError.NETWORK)), failures)
            assertEquals(1, server.requestCount)
        }
    }

    /** What it names would be asked by libVLC itself, past the gate and with no header. */
    @Test
    fun aManifestThatIsNotHlsIsNotRead() {
        withServer({ MockResponse(body = "\n<?xml version=\"1.0\"?><MPD><BaseURL>http://other.test/</BaseURL></MPD>") }) { server ->
            assertNotEquals(200, statusOf(serve(PlaybackItem(server.at("/1.mpd")))))
            assertEquals(listOf(PlaybackState.Failed(PlaybackError.FORMAT)), failures)
        }
    }

    /** Lists that libVLC is given as they are, and that mpv would open the addresses of. */
    @Test
    fun aListThatMpvFollowsIsRefusedToItAloneAndNoStreamIsTakenForOne() {
        val named = "http://other.test/1.ts"
        val pls = "[playlist]\nFile1=$named\n"
        val lists = listOf(
            pls, "\uFEFF\n$pls", "$pls\u0001", "# mpv EDL v0\n$named\n\u0001", "[Reference]\nRef1=$named\n", "[InternetShortcut]\nURL=$named\n",
            "$named\n", "ffconcat version 1.0\n", "FILE \"1.ts\" WAVE\n", "PK\u0003\u0004\u0000", " ".repeat(2_000) + "<MPD/>",
        ).map { it.toByteArray() } + "\uFEFF$pls".toByteArray(Charsets.UTF_16LE)
        // Packets, silence in MP3 from the middle of a frame, and nothing at all.
        val streams = listOf(read(streams.playable.url), ByteArray(1_000) { 0x55 } + byteArrayOf(-1, -5, 0x50, 0), "FLV\u0001".toByteArray(), ByteArray(0))
        StreamRelay(okHttp, "QorveL-test/0", gate, isForMpv = true).use { forMpv ->
            for (body in lists + streams) withServer({ MockResponse.Builder().body(Buffer().write(body)).build() }) { server ->
                fun answerOf(relay: StreamRelay): Int {
                    failures.clear()
                    return statusOf(checkNotNull(relay.serve(PlaybackItem(server.at("/1.m3u")), gate.ticket(), received) { failures += it }))
                }
                val what = String(body.copyOf(minOf(body.size, 20)))
                assertEquals(what, 200, answerOf(relay))
                assertEquals(what, if (body in streams) 200 else 502, answerOf(forMpv))
                assertEquals(what, if (body in streams) emptyList() else listOf(PlaybackState.Failed(PlaybackError.FORMAT)), failures)
            }
        }
    }

    /** As mpv asks, held to the relay: what is of another server is asked of nobody. */
    @Test
    fun askedAsAProxyItGivesItsOwnStreamAlone() {
        fun answerTo(asked: String, port: Int) = Socket("127.0.0.1", port).use { socket ->
            socket.getOutputStream().write("GET $asked HTTP/1.1\r\n\r\n".toByteArray())
            socket.getInputStream().bufferedReader().readLine()
        }
        val local = serve(streams.playable)
        val port = local.toHttpUrl().port
        assertEquals("HTTP/1.1 404 Not Found", answerTo(streams.otherPlayable.url, port))
        assertEquals("HTTP/1.1 404 Not Found", answerTo(streams.playable.url, port))
        assertEquals(0, streams.requests.size)
        assertEquals("HTTP/1.1 200 OK", answerTo(local, port))
    }

    /** Encrypted, a segment or a key may begin with any byte, as may a part of the stream itself. */
    @Test
    fun aSegmentAKeyOrAPartMayBeginAsAManifestDoes() {
        val key = ByteArray(16) { (0x3C + it).toByte() }
        val segment = ByteArray(1_880) { (0x3C - it).toByte() }
        val answers = mapOf("/key" to key, "/a.ts" to segment)
        withServer({ request ->
            val body = answers[request.url.encodedPath]
            if (body == null) MockResponse(body = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:2,\na.ts\n") else MockResponse.Builder().body(Buffer().write(body)).build()
        }) { server ->
            val playlist = String(read(serve(PlaybackItem(server.at("/index.m3u8")))))
            assertArrayEquals(key, read(playlist.substringAfter("URI=\"").substringBefore('"')))
            assertArrayEquals(segment, read(named(playlist).single()))
        }
        withServer({ MockResponse(code = 206, headers = headersOf("Content-Range", "bytes 4-5/10"), body = "<b") }) { server ->
            assertEquals("<b", String(connect(serve(PlaybackItem(server.at("/1.ts"))), "bytes=4-").inputStream.readBytes()))
        }
        assertEquals(emptyList<PlaybackState.Failed>(), failures)
    }

    private fun named(playlist: String) = playlist.lines().filter { it.isNotEmpty() && !it.startsWith("#") }

    private fun playlistOf(names: Iterable<String>) = names.joinToString("\n", prefix = "#EXTM3U\n", postfix = "\n") { "#EXTINF:2,\n$it" }

    @Test
    fun aLongPlaylistIsReadAgainWithAllItNames() {
        withServer({ if ("m3u8" in it.url.encodedPath) MockResponse(body = playlistOf((0..10_000).map { "$it.ts" })) else MockResponse(body = "segment") }) { server ->
            val address = serve(PlaybackItem(server.at("/index.m3u8")))
            val first = named(String(read(address)))
            assertEquals(10_001, first.size)
            assertEquals("segment", String(read(first.first())))
            assertEquals(first, named(String(read(address))))
            assertEquals("segment", String(read(first.first())))
            assertEquals("segment", String(read(first.last())))
        }
        assertEquals(emptyList<PlaybackState.Failed>(), failures)
    }

    /** As a live does for as long as it is watched, a new token for each address at times. */
    @Test
    fun aPlaylistThatNamesNewAddressesEachTimeIsReadForGood() {
        val versions = AtomicLong()
        withServer({ request ->
            when (request.url.encodedPath) {
                "/index.m3u8" -> MockResponse(body = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nvariant.m3u8\n")
                "/variant.m3u8" -> versions.incrementAndGet().let { version -> MockResponse(body = playlistOf((0 until 5_000).map { "$it.ts?token=$version" })) }
                else -> MockResponse(body = "segment")
            }
        }) { server ->
            val address = serve(PlaybackItem(server.at("/index.m3u8")))
            val variant = named(String(read(address))).single()
            val read = (1..5).map { named(String(read(variant))) }
            assertEquals("segment", String(read(read.last().first())))
            assertEquals("asked for a little late", "segment", String(read(read[3].first())))
            assertEquals("forgotten in the end", 404, statusOf(read.first().first()))
            assertEquals("the first playlist still", variant, named(String(read(address))).single())
        }
        assertEquals(emptyList<PlaybackState.Failed>(), failures)
    }

    private fun relayThreads() = Thread.getAllStackTraces().keys.count { it.name == "vlc-relay" && it.isAlive }

    /** Any app of the device may connect to it. */
    @Test
    fun connectionsThatAskNothingTakeLittleAndStopNoStream() {
        val address = serve(streams.playable)
        val before = relayThreads()
        val silent = List(SILENT) { Socket("127.0.0.1", address.toHttpUrl().port) }
        try {
            assertArrayEquals(read(streams.playable.url), read(address))
            await("few threads, not ${relayThreads()}") { relayThreads() - before < SILENT / 2 }
        } finally {
            silent.forEach(Socket::close)
        }
    }

    @Test
    fun aRequestThatNeverEndsIsNotWaitedFor() {
        StreamRelay(okHttp, "QorveL-test/0", gate, requestTimeout = 300.milliseconds).use { hurried ->
            val port = checkNotNull(hurried.serve(streams.playable, gate.ticket(), received) {}).toHttpUrl().port
            Socket("127.0.0.1", port).use { slow ->
                slow.soTimeout = 1
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                var isClosed = false
                while (!isClosed && System.nanoTime() < deadline) {
                    Thread.sleep(50)
                    isClosed = try {
                        slow.getOutputStream().write('x'.code)
                        slow.getInputStream().read() < 0
                    } catch (_: SocketTimeoutException) {
                        false
                    } catch (_: IOException) {
                        true
                    }
                }
                assertTrue("still waited for", isClosed)
            }
        }
    }

    /** The device may be short of files for an instant. */
    @Test
    fun aConnectionThatCannotBeTakenDoesNotEndTheRelay() {
        val refusals = AtomicLong(2)
        val failing = object : ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) {
            override fun accept(): Socket = if (refusals.getAndDecrement() > 0) throw IOException("too many open files") else super.accept()
        }
        StreamRelay(okHttp, "QorveL-test/0", gate, newServer = { failing }).use { relay ->
            val address = checkNotNull(relay.serve(streams.playable, gate.ticket(), received) { failures += it })
            val connection = connect(address).apply { readTimeout = 2_000 }
            assertArrayEquals(read(streams.playable.url), connection.inputStream.use { it.readBytes() })
        }
    }

    /** Closed by another thread as its stream is opened: Android 7 says so by a [NullPointerException], which would end the app. */
    @Test
    fun aConnectionClosedAsItIsOpenedIsOneThatIsGone() {
        val opened = AtomicInteger()
        val lost = AtomicReference("")
        fun <T> orLost(what: String, open: () -> T): T = if (lost.get() == what) throw NullPointerException("throw with null exception") else open()
        val listening = object : ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) {
            override fun accept(): Socket = object : Socket() {
                override fun getInputStream(): InputStream = orLost("input") { super.getInputStream() }.also { opened.incrementAndGet() }

                override fun getOutputStream(): OutputStream = orLost("output") { super.getOutputStream() }
            }.also(::implAccept)
        }
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
        try {
            StreamRelay(okHttp, "QorveL-test/0", gate, newServer = { listening }).use { relay ->
                val address = checkNotNull(relay.serve(streams.playable, gate.ticket(), received) { failures += it })
                val port = address.toHttpUrl().port
                fun Socket.ask(path: String): Int {
                    soTimeout = TIMEOUT_MS.toInt()
                    getOutputStream().write("GET $path HTTP/1.1\r\n\r\n".toByteArray())
                    return getInputStream().read()
                }
                Socket("127.0.0.1", port).use { silent ->
                    await("the first one") { opened.get() == 1 }
                    for ((what, path) in listOf("input" to "/none", "output" to "/none", "output" to address.toHttpUrl().encodedPath)) {
                        lost.set(what)
                        // It may be closed before all that it is asked was read.
                        repeat(SILENT / 2) { Socket("127.0.0.1", port).use { gone -> assertEquals(what, -1, runCatching { gone.ask(path) }.getOrDefault(-1)) } }
                    }
                    lost.set("")
                    assertEquals("it kept its place", 'H'.code, silent.ask(address.toHttpUrl().encodedPath))
                }
                assertArrayEquals(read(streams.playable.url), read(address))
            }
            assertEquals(emptyList<Throwable>(), uncaught)
            assertEquals(emptyList<PlaybackState.Failed>(), failures)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun aListIsKnownBehindItsByteOrderMarkAndItsBlanks() {
        withServer({ MockResponse(body = "\uFEFF\r\n#EXTM3U\nhttp://other.test/1.ts\n") }) { server ->
            val playlist = String(read(serve(PlaybackItem(server.at("/live")))))
            assertTrue(playlist, playlist.startsWith("#EXTM3U\nhttp://127.0.0.1:"))
            assertFalse(playlist, "other.test" in playlist)
        }
        withServer({ MockResponse(body = "\uFEFF<MPD/>") }) { server ->
            assertNotEquals(200, statusOf(serve(PlaybackItem(server.at("/1.mpd")))))
        }
        assertEquals(listOf(PlaybackState.Failed(PlaybackError.FORMAT)), failures)
    }

    /** libVLC would open the addresses of a list by itself. */
    @Test
    fun whatIsNoListIsNotSaidToBeOne() {
        val types = listOf("application/vnd.apple.mpegurl" to null, "application/dash+xml" to null, "video/mp2t" to "video/mp2t")
        for ((sent, told) in types) withServer({ MockResponse(headers = headersOf("Content-Type", sent), body = "stream") }) { server ->
            assertEquals(told, connect(serve(PlaybackItem(server.at("/1.ts")))).getHeaderField("Content-Type"))
        }
    }

    @Test
    fun aPartOfASegmentIsAskedAsAPart() {
        withServer({ MockResponse(code = 206, headers = headersOf("Content-Range", "bytes 4-5/10"), body = "ab") }) { server ->
            val answer = connect(serve(PlaybackItem(server.at("/1.ts"))), "bytes=4-5")
            assertEquals(206 to "bytes 4-5/10", answer.responseCode to answer.getHeaderField("Content-Range"))
            assertEquals("bytes=4-5", server.takeRequest().headers["Range"])
            // From its beginning is the whole: some panels refuse a part of a live stream.
            connect(serve(PlaybackItem(server.at("/1.ts"))), "bytes=0-").responseCode
            assertNull(server.takeRequest().headers["Range"])
        }
    }

    private val movie = ByteArray(64) { it.toByte() }

    private fun movieParts(request: RecordedRequest, gives: Boolean = true): MockResponse {
        val from = request.headers["Range"].takeIf { gives }?.substringAfter('=')?.substringBefore('-')?.toInt()
        val answer = MockResponse.Builder().body(Buffer().write(movie, from ?: 0, movie.size - (from ?: 0)))
        return if (from == null) answer.build() else answer.code(206).addHeader("Content-Range", "bytes $from-63/64").build()
    }

    /** Told that parts are given, libVLC lets the movie be moved in. */
    @Test
    fun aMovieToMoveInIsAskedInPartsFromItsBeginningOn() {
        withServer({ movieParts(it) }) { server ->
            val address = serve(PlaybackItem(server.at("/1.mkv"), isMovable = true))
            for (from in listOf(0, 40)) {
                val answer = connect(address, "bytes=$from-")
                assertEquals(206 to "bytes $from-63/64", answer.responseCode to answer.getHeaderField("Content-Range"))
                assertArrayEquals(movie.copyOfRange(from, 64), answer.inputStream.use { it.readBytes() })
                assertEquals("bytes=$from-", server.takeRequest().headers["Range"])
            }
        }
    }

    /** From its beginning it plays; anywhere else, libVLC would take what it gets for the part it asked. */
    @Test
    fun aMovieGivenWholeOnlyIsNeverTakenForAPart() {
        withServer({ movieParts(it, gives = false) }) { server ->
            val address = serve(PlaybackItem(server.at("/1.mkv"), isMovable = true))
            val whole = connect(address, "bytes=0-")
            assertEquals(200 to null, whole.responseCode to whole.getHeaderField("Accept-Ranges"))
            assertArrayEquals(movie, whole.inputStream.use { it.readBytes() })
            assertEquals(502, connect(address, "bytes=40-").responseCode)
        }
    }

    /** Said from the answer the server already gave to libVLC: no request of its own, and none until the movie is asked for. */
    @Test
    fun itSaysWhetherTheServerOfAMovieGivesPartsFromItsFirstAnswer() {
        for ((gives, expected) in listOf(true to true, false to false)) {
            withServer({ movieParts(it, gives) }) { server ->
                val address = serve(PlaybackItem(server.at("/1.mkv"), isMovable = true))
                assertNull("not before the answer", relay.givesParts)
                assertEquals(0, server.requestCount)
                connect(address, "bytes=0-").inputStream.use { it.readBytes() }
                assertEquals(expected, relay.givesParts)
                assertEquals("the one request libVLC made", 1, server.requestCount)
            }
        }
    }

    /** A live stream or a replay is not asked for in parts, and says nothing of them. */
    @Test
    fun itSaysNothingOfThePartsOfWhatIsNotToBeMovedIn() {
        withServer({ movieParts(it, gives = false) }) { server ->
            connect(serve(PlaybackItem(server.at("/1.ts"))), "bytes=0-").inputStream.use { it.readBytes() }
            assertNull(relay.givesParts)
        }
    }

    /** libVLC opens the next part before it closes the one before. */
    @Test
    fun anotherPartOfAMovieClosesTheOneBeforeFirst() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = movieParts(request).newBuilder().throttleBody(1, 1, TimeUnit.SECONDS).build()
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            WatchedConnections(server.port).use { connections ->
                val address = serve(PlaybackItem(connections.url("/1.mkv"), isMovable = true))
                for (from in listOf(0, 40)) {
                    assertEquals(from, connect(address, "bytes=$from-").inputStream.read())
                    // Long enough to be counted beside another.
                    Thread.sleep(100)
                }
                assertEquals("open at once, as the provider saw them", 1, connections.most())
                assertEquals(1, connections.openNow())
                assertEquals(2, connections.openedSoFar())
                assertEquals("left, not failed", emptyList<PlaybackState.Failed>(), failures)
            }
        }
    }

    @Test
    fun nobodyElseGetsAStreamFromIt() {
        val address = serve(streams.playable).toHttpUrl()
        val guesses = listOf("/", "/0.ts", "/${"0".repeat(32)}/0.ts", address.encodedPath.replace("/0.", "/1."))
        guesses.forEach { assertEquals(it, 404, statusOf(address.newBuilder().encodedPath(it).build().toString())) }
        assertEquals(0, streams.requests.size)
        serve(streams.otherPlayable)
        assertEquals("one left", 404, statusOf(address.toString()))
    }

    @Test
    fun zappingNeverHoldsTwoStreamsAtOnce() {
        val silent = CountDownLatch(1)
        withServer({ MockResponse(body = "never").also { silent.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) } }) { server ->
            WatchedConnections(server.port).use { watched ->
                repeat(5) { zap ->
                    val address = serve(PlaybackItem(watched.url("/$zap.ts")))
                    thread(isDaemon = true) { runCatching { read(address) } }
                    await("stream $zap") { watched.openedSoFar() == zap + 1 }
                }
                assertEquals(1, watched.most())
                relay.leave()
                await("closed") { watched.openNow() == 0 }
                assertEquals(emptyList<PlaybackState.Failed>(), failures)
                silent.countDown()
            }
        }
    }

    /** A player that reads a stream as libVLC does, from a connection of its own. */
    private class Player(address: String) : AutoCloseable {
        private val socket = Socket("127.0.0.1", address.toHttpUrl().port).apply {
            soTimeout = 300
            getOutputStream().write("GET ${address.toHttpUrl().encodedPath} HTTP/1.1\r\n\r\n".toByteArray())
        }
        private val given = ByteArrayOutputStream()

        /** The stream given so far, without the head of the answer: empty until that head is there. */
        val stream: ByteArray
            get() {
                val all = given.toByteArray()
                val head = String(all, Charsets.ISO_8859_1).indexOf("\r\n\r\n")
                return if (head < 0) ByteArray(0) else all.copyOfRange(head + 4, all.size)
            }

        /** As [readOn], but waits for the stream to begin, however late its server answers: a silence says nothing before. */
        fun readFromTheStart(): Boolean {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
            while (readOn()) {
                if (stream.isNotEmpty()) return true
                if (System.nanoTime() > deadline) throw AssertionError("never: the beginning of the stream")
            }
            return false
        }

        /** Reads all there is, up to a silence; false once it is told that nothing more comes. */
        fun readOn(): Boolean {
            val buffer = ByteArray(64 * 1024)
            try {
                while (true) {
                    val read = socket.getInputStream().read(buffer)
                    if (read < 0) return false
                    given.write(buffer, 0, read)
                }
            } catch (_: SocketTimeoutException) {
                return true
            }
        }

        override fun close() = socket.close()
    }

    /** Has [use] read a stream whose server sends some of it, then nothing. */
    private fun withSilentStream(use: (WatchedConnections, Player) -> Unit) = MockWebServer().use { server ->
        val stream = TestStreams.ts.first()
        server.dispatcher = TestStreams.stallingDispatcher(stream, TestStreams.Stall.SILENT)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        WatchedConnections(server.port).use { connections ->
            Player(serve(PlaybackItem(connections.url(stream.path)))).use { player ->
                assertTrue("over before it is left", player.readFromTheStart())
                use(connections, player)
            }
        }
    }

    /** At the end of a stream, libVLC plays out the sound it has before it stops. */
    @Test
    fun aStreamLeftIsClosedAtItsServerAndDoesNotEndForThePlayerYet() = withSilentStream { connections, player ->
        val left = relay.leave()
        await("closed at its server") { connections.openNow() == 0 }
        gate.awaitClosed()
        assertTrue("told that the stream ends", player.readOn())
        left.close()
        assertFalse("open once the player has stopped", player.readOn())
    }

    /** libVLC reads the segments of a list from a thread of its own, which its stop waits for and does not interrupt. */
    @Test
    fun aSegmentLeftIsClosedToThePlayerAtOnce() = MockWebServer().use { server ->
        val list = TestStreams.hls.first()
        server.dispatcher = TestStreams.stallingDispatcher(list, TestStreams.Stall.SILENT)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val main = String(read(serve(PlaybackItem(server.at(list.path)))))
        val variant = named(main).first()
        Player(named(String(read(variant)))[1]).use { player ->
            assertTrue("over before it is left", player.readFromTheStart())
            relay.leave()
            assertFalse("still open", player.readOn())
        }
    }

    /** The list of a live stream is read again and again from that thread too, be it the stream itself. */
    @Test
    fun aListReadAgainIsClosedToThePlayerAtOnceWhenLeft() {
        val silent = CountDownLatch(1)
        val asked = AtomicLong()
        withServer({ MockResponse(body = playlistOf(listOf("0.ts"))).also { if (asked.incrementAndGet() > 1) silent.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) } }) { server ->
            val address = serve(PlaybackItem(server.at("/index.m3u8")))
            assertEquals(1, named(String(read(address))).size)
            Player(address).use { player ->
                await("read again") { asked.get() == 2L }
                assertTrue("over before it is left", player.readOn())
                relay.leave()
                assertFalse("still open", player.readOn())
            }
            silent.countDown()
        }
    }

    /** Has [use] read [stream] twice at once, up to where its server says nothing more, from a relay whose connections fail as they close. */
    private fun withClosingsThatFail(stream: TestStream, what: (String) -> String, use: (StreamRelay, List<Player>) -> Unit) = MockWebServer().use { server ->
        server.dispatcher = TestStreams.stallingDispatcher(stream, TestStreams.Stall.SILENT, everyTime = true)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val failing = object : ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) {
            override fun accept(): Socket {
                val socket = object : Socket() {
                    override fun close() {
                        super.close()
                        throw IOException("closed, but not without a failure")
                    }
                }
                implAccept(socket)
                return socket
            }
        }
        StreamRelay(okHttp, "QorveL-test/0", gate, newServer = { failing }).use { relay ->
            val address = what(checkNotNull(relay.serve(PlaybackItem(server.at(stream.path)), gate.ticket(), received) { failures += it }))
            Player(address).use { one ->
                Player(address).use { other ->
                    val players = listOf(one, other)
                    players.forEach { assertTrue("over before it is left", it.readFromTheStart()) }
                    use(relay, players)
                }
            }
        }
    }

    /** The main thread leaves: what a closing throws there would end the app. */
    @Test
    fun aConnectionThatFailsToCloseKeepsNoOtherOpenOnceLeft() =
        withClosingsThatFail(TestStreams.hls.first(), { named(String(read(named(String(read(it))).first())))[1] }) { relay, players ->
            relay.leave()
            players.forEach { assertFalse("still open", it.readOn()) }
        }

    @Test
    fun aConnectionThatFailsToCloseKeepsNoOtherOpenOnceThePlayerHasStopped() = withClosingsThatFail(TestStreams.ts.first(), { it }) { relay, players ->
        relay.leave().close()
        players.forEach { assertFalse("still open", it.readOn()) }
    }

    /** libVLC may never stop. */
    @Test
    fun aPlayerThatNeverStopsIsLeftInTheEnd() = withSilentStream { _, player ->
        relay.leave()
        await("closed to the player") { !player.readOn() }
    }

    @Test
    fun aRelayThatClosesWaitsForNoPlayer() = withSilentStream { _, player ->
        relay.close()
        assertFalse("still open", player.readOn())
    }

    /** libVLC obeys nothing while it waits for the network: the format has packets that mean nothing, which end that wait. */
    @Test
    fun aBroadcastLeftGoesOnForAMomentWithPacketsThatMeanNothing() = withSilentStream { _, player ->
        val before = player.stream.size
        relay.leave()
        await("packets after the $before bytes of the stream") {
            player.readOn()
            player.stream.size > before + 188
        }
        val packets = player.stream.toList().chunked(188)
        assertEquals("a packet cut short", 188, packets.last().size)
        packets.forEachIndexed { index, packet -> assertEquals("packet $index", 0x47.toByte(), packet.first()) }
        assertEquals(listOf(0x47, 0x1F, 0xFF, 0x10).map(Int::toByte), packets.last().take(4))
    }

    /** A movie comes faster than it plays: what waits for the player to read it does not hold the next stream. */
    @Test
    fun aPlayerThatReadsNothingKeepsNoTurnOnceLeft() {
        withServer({ MockResponse.Builder().body(Buffer().write(ByteArray(32 * 1024 * 1024))).build() }) { server ->
            Player(serve(PlaybackItem(server.at("/1.mkv")))).use {
                var before = -1L
                await("a player that has all it can hold") { (received.get() > 0 && received.get() == before).also { before = received.get(); Thread.sleep(200) } }
                relay.leave()
                val from = System.nanoTime()
                gate.awaitClosed()
                val tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from)
                assertTrue("its turn given back after $tookMs ms", tookMs < 1_000)
            }
        }
    }

    @Test
    fun onlyHttpIsRelayed() {
        listOf("rtsp://a.test/1", "file:///a.ts", "nothing").forEach { assertNull(it, relay.serve(PlaybackItem(it), gate.ticket(), received) {}) }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SILENT = 100
    }
}
