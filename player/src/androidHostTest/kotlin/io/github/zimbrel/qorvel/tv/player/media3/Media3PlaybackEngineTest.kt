package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.net.HomeNetworkClosedException
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.CopyOnWriteArrayList

/** The Media3 engine itself: one player per engine, the channel's headers, nothing in the logs. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class Media3PlaybackEngineTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val streams = LocalStreamServer()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val players = mutableListOf<ExoPlayer>()

    private val gate = StreamGate()

    private val engine = Media3PlaybackEngine(
        context = context,
        okHttp = okHttp,
        defaultUserAgent = DEFAULT_USER_AGENT,
        gate = gate,
        playerFactory = { realPace.create(it).also(players::add) },
    )

    @After
    fun tearDown() {
        if (players.none { it.isReleased }) engine.release()
        realPace.close()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    @Test
    fun zappingKeepsTheOnePlayer() {
        engine.prepare(streams.playable)
        engine.play()
        awaitRequestOf(streams.playable)
        engine.prepare(streams.otherPlayable)
        engine.play()
        awaitRequestOf(streams.otherPlayable)
        assertEquals(1, players.size)
    }

    @Test
    fun theChannelUserAgentAndRefererAreSentOnce() {
        val item = PlaybackItem(streams.playable.url, mapOf("User-Agent" to "ChannelAgent/1.0", "Referer" to "http://referer.test/"))
        engine.prepare(item)
        engine.play()
        val request = awaitRequestOf(item)
        assertEquals(listOf("ChannelAgent/1.0"), request.headers.values("User-Agent"))
        assertEquals(listOf("http://referer.test/"), request.headers.values("Referer"))
    }

    @Test
    fun aRedirectInsideTheChannelOriginKeepsItsHeaders() {
        MockWebServer().use { panel ->
            panel.enqueue(redirectTo("/real.ts"))
            panel.enqueue(MockResponse(code = 404))
            panel.start()
            engine.prepare(PlaybackItem(panel.url("/live.ts").toString(), CHANNEL_HEADERS))
            engine.play()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panel.requestCount >= 2 } // or more: Media3 retries a 404
            panel.takeRequest()
            val followed = panel.takeRequest()
            assertEquals("/real.ts", followed.url.encodedPath)
            assertEquals(listOf("http://referer.test/"), followed.headers.values("Referer"))
            assertEquals(listOf("ChannelAgent/1.0"), followed.headers.values("User-Agent"))
        }
    }

    @Test
    fun aStreamRedirectedToAnotherOriginKeepsTheUserAgentAndTheReferer() {
        MockWebServer().use { panel ->
            panel.enqueue(redirectTo(streams.playable.url))
            panel.start()
            engine.prepare(PlaybackItem(panel.url("/live.ts").toString(), CHANNEL_HEADERS))
            engine.play()
            val followed = awaitRequestOf(streams.playable)
            assertEquals(listOf("http://referer.test/"), panel.takeRequest().headers.values("Referer"))
            assertOnlyTheStreamHeadersOf(followed)
        }
    }

    @Test
    fun theSegmentsOfAPlaylistRedirectedElsewhereGetTheUserAgentAndTheReferer() {
        MockWebServer().use { panel ->
            panel.enqueue(redirectTo(streams.otherPlayable.url))
            panel.start()
            engine.prepare(PlaybackItem(panel.url("/live.m3u8").toString(), CHANNEL_HEADERS))
            engine.play()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { streams.requests.any { it.url.encodedPath.endsWith(".ts") } }
            streams.requests.forEach(::assertOnlyTheStreamHeadersOf)
        }
    }

    @Test
    fun theSegmentsAPlaylistTakesFromAnotherHostGetTheUserAgentAndTheReferer() {
        MockWebServer().use { panel ->
            val segment = streams.playable.url
            panel.enqueue(MockResponse(body = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\n$segment\n#EXT-X-ENDLIST\n"))
            panel.start()
            engine.prepare(PlaybackItem(panel.url("/live.m3u8").toString(), CHANNEL_HEADERS))
            engine.play()
            assertOnlyTheStreamHeadersOf(awaitRequestOf(streams.playable))
            assertEquals(listOf("session=fake-token"), panel.takeRequest().headers.values("Cookie"))
        }
    }

    @Test
    fun withoutAChannelUserAgentTheDefaultOneIsSent() {
        engine.prepare(streams.playable)
        engine.play()
        val request = awaitRequestOf(streams.playable)
        assertEquals(listOf(DEFAULT_USER_AGENT), request.headers.values("User-Agent"))
        assertTrue(request.headers.values("Referer").isEmpty())
    }

    @Test
    fun aFailedStreamLeavesNeitherItsAddressNorItsHeaderValuesInTheLogs() {
        ShadowLog.clear()
        val item = PlaybackItem(
            streams.url("/live/$SECRET_USER/$SECRET_PASSWORD/404.ts"),
            mapOf("User-Agent" to SECRET_AGENT, "Referer" to "http://$SECRET_REFERER.test/"),
        )
        engine.prepare(item)
        engine.play()
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
        val logged = logged()
        assertTrue("Media3 logged nothing about the failure", logged.isNotEmpty())
        listOf(SECRET_USER, SECRET_PASSWORD, SECRET_AGENT, SECRET_REFERER).forEach { secret ->
            assertFalse("a log carries a secret value", secret in logged)
        }
    }

    @Test
    fun aStreamRefusedForOneConnectionTooManyIsToldApartFromABrokenOne() {
        val errors = listOf(403, 509, 503).map { status ->
            MockWebServer().use { panel ->
                panel.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: mockwebserver3.RecordedRequest) = MockResponse(code = status)
                }
                panel.start()
                engine.prepare(PlaybackItem(panel.url("/live.ts").toString()))
                engine.play()
                RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
                (engine.state.value as PlaybackState.Failed).error
            }
        }
        assertEquals(listOf(PlaybackError.LIMIT_REACHED, PlaybackError.LIMIT_REACHED, PlaybackError.NETWORK), errors)
    }

    /** Whatever status a panel answered, asking again at once would be a burst: the engine fails at the first. */
    @Test
    fun aStreamAnsweredWithAStatusIsAskedOnce() {
        val asked = listOf(403, 404, 503).map { status ->
            MockWebServer().use { panel ->
                panel.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: mockwebserver3.RecordedRequest) = MockResponse(code = status)
                }
                panel.start()
                engine.prepare(PlaybackItem(panel.url("/live/fictive-user/fictive-pass/7.ts").toString()))
                engine.play()
                RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
                waitFor(RESOLVING_MS)
                panel.requestCount
            }
        }
        assertEquals(listOf(1, 1, 1), asked)
    }

    /** A refused variant is no reason to ask the panel for the next one: that is a second request for one refusal. */
    @Test
    fun aVariantAnsweredWithAStatusIsNotSwappedForAnother() {
        val asked = listOf(403, 404, 503).map { status ->
            MockWebServer().use { panel ->
                panel.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: mockwebserver3.RecordedRequest) = when (request.url.encodedPath) {
                        "/list.m3u8" -> MockResponse(
                            body = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000\nhigh.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=1000\nlow.m3u8\n",
                        )
                        else -> MockResponse(code = status)
                    }
                }
                panel.start()
                engine.prepare(PlaybackItem(panel.url("/list.m3u8").toString()))
                engine.play()
                RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
                waitFor(RESOLVING_MS)
                panel.requestCount
            }
        }
        assertEquals(listOf(2, 2, 2), asked)
    }

    /** The status a panel refuses a stream with is what tells why: a limit, a ban, a stream gone. */
    @Test
    fun aStreamRefusedTellsTheStatusItGotInItsStateAndInTheLog() {
        ShadowLog.clear()
        val failed = MockWebServer().use { panel ->
            panel.dispatcher = object : Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest) = MockResponse(code = 404)
            }
            panel.start()
            engine.prepare(PlaybackItem(panel.url("/live/$SECRET_USER/$SECRET_PASSWORD/7.ts").toString()))
            engine.play()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
            engine.state.value
        }
        assertEquals(PlaybackState.Failed(PlaybackError.NETWORK, httpStatus = 404), failed)
        val logged = logged()
        assertTrue("no log tells the status", "HTTP 404" in logged)
        assertTrue("no log tells the error", "InvalidResponseCodeException" in logged)
        listOf(SECRET_USER, SECRET_PASSWORD).forEach { assertFalse("a log carries a secret value", it in logged) }
    }

    @Test
    fun aStreamOfAHomeNetworkClosedToTheAppIsAskedForOnceAndSaidToBeSo() {
        val asked = AtomicInteger()
        val shut = okHttp.newBuilder().addInterceptor { asked.incrementAndGet(); throw HomeNetworkClosedException() }.build()
        val engine = Media3PlaybackEngine(context, shut, DEFAULT_USER_AGENT, gate = gate, playerFactory = { realPace.create(it).also(players::add) })
        engine.prepare(PlaybackItem("http://192.168.1.20/live/1.ts"))
        engine.play()
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
        assertEquals(PlaybackState.Failed(PlaybackError.HOME_NETWORK), engine.state.value)
        assertEquals(1, asked.get())
        engine.release()
    }

    /** As a panel sends its streams to the server that has room: no header of the source's own, the default User-Agent kept. */
    @Test
    fun aStreamWithoutHeadersOfItsOwnFollowsARedirectToAnotherServer() {
        MockWebServer().use { panel ->
            panel.enqueue(redirectTo(streams.playable.url))
            panel.start()
            engine.prepare(PlaybackItem(panel.url("/live/$SECRET_USER/$SECRET_PASSWORD/7.ts").toString()))
            engine.play()
            val followed = awaitRequestOf(streams.playable)
            assertEquals(listOf(DEFAULT_USER_AGENT), followed.headers.values("User-Agent"))
            assertFalse(engine.state.value is PlaybackState.Failed)
        }
    }

    /**
     * A panel counts the streams an account holds, and may bar it for two, even for an instant: through fast zapping, each one is
     * closed before the next opens, as the panel sees it.
     */
    @Test
    fun zappingFastNeverHoldsTwoStreamsAtOnce() {
        val stream = okHttp.newCall(Request.Builder().url(streams.playable.url).build()).execute().use { it.body.bytes() }
        CountingPanel(stream).use { panel ->
            engine.prepare(PlaybackItem(panel.url("/live/fictive-user/fictive-pass/1.ts")))
            engine.play()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panel.asked.isNotEmpty() }
            for (channel in 2..5) engine.prepare(PlaybackItem(panel.url("/live/fictive-user/fictive-pass/$channel.ts")))
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { "/live/fictive-user/fictive-pass/5.ts" in panel.asked }
            waitFor(RESOLVING_MS)
            engine.stop()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panel.openNow() == 0 }
            assertEquals("streams open at once, as the panel saw them", 1, panel.most())
        }
    }

    /**
     * As from one live channel to the next: the last one paused, not stopped, while the address of the next is composed, then the
     * next one prepared. The panel sees the stream of the last one closed before the next one opens.
     */
    @Test
    fun aChannelPausedForTheNextNeverHoldsTwoStreamsAtOnce() {
        val stream = okHttp.newCall(Request.Builder().url(streams.playable.url).build()).execute().use { it.body.bytes() }
        CountingPanel(stream).use { panel ->
            engine.prepare(PlaybackItem(panel.url("/live/fictive-user/fictive-pass/1.ts")))
            engine.play()
            for (channel in 2..4) {
                RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panel.asked.size == channel - 1 }
                waitFor(RESOLVING_MS)
                engine.pause()
                waitFor(RESOLVING_MS)
                engine.prepare(PlaybackItem(panel.url("/live/fictive-user/fictive-pass/$channel.ts")))
                engine.play()
            }
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panel.asked.size == 4 }
            waitFor(RESOLVING_MS)
            engine.stop()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panel.openNow() == 0 }
            assertEquals("streams open at once, as the panel saw them", 1, panel.most())
        }
    }

    /** A status of failure on a stream holds back what can do without its server: the short guides, the logos. */
    @Test
    fun aStreamFailedWithAStatusRestsItsServer() {
        val rests = listOf(503, 404).associateWith { status ->
            MockWebServer().use { panel ->
                panel.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: mockwebserver3.RecordedRequest) = MockResponse(code = status)
                }
                panel.start()
                engine.prepare(PlaybackItem(panel.url("/live/fictive-user/fictive-pass/7.ts").toString()))
                engine.play()
                RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
                runBlocking { gate.pacer.resting(panel.url("/").host, panel.port) }
            }
        }
        assertEquals(mapOf(503 to true, 404 to false), rests)
    }

    /** With a second engine, as a screen made again before the last one let its own go. */
    @Test
    fun twoEnginesNeverHoldTwoStreamsAtOnce() {
        val stream = okHttp.newCall(Request.Builder().url(streams.playable.url).build()).execute().use { it.body.bytes() }
        val other = Media3PlaybackEngine(context, okHttp, DEFAULT_USER_AGENT, gate = gate, playerFactory = { realPace.create(it).also(players::add) })
        CountingPanel(stream).use { panel ->
            engine.prepare(PlaybackItem(panel.url("/live/fictive-user/fictive-pass/1.ts")))
            engine.play()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panel.asked.isNotEmpty() }
            other.prepare(PlaybackItem(panel.url("/live/fictive-user/fictive-pass/2.ts")))
            other.play()
            engine.release()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panel.asked.size == 2 }
            waitFor(RESOLVING_MS)
            other.release()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { panel.openNow() == 0 }
            assertEquals("streams open at once, as the panel saw them", 1, panel.most())
        }
    }

    /** Asked again, its address would give it from the beginning: whoever knows how much of it was seen asks for the rest. */
    @Test
    fun aRecordingCutShortFailsWhereItIsInsteadOfStartingOver() = failsOnceCutShort(isRecording = true)

    /** Asked again by the player, it would be at once and over and over, at an address that may be good for one play. */
    @Test
    fun aLiveCutShortFailsInsteadOfBeingAskedAgain() = failsOnceCutShort(isRecording = false)

    private fun failsOnceCutShort(isRecording: Boolean) {
        MockWebServer().use { panel ->
            panel.dispatcher = object : Dispatcher() {
                // Without a length, as a panel sends a live, or what it reads from its archive.
                override fun dispatch(request: mockwebserver3.RecordedRequest) = TestStreams.lostMidway(TestStreams.ts.first().path)
            }
            panel.start()
            engine.prepare(PlaybackItem(panel.url("/stream.ts").toString(), isRecording = isRecording))
            engine.play()
            val states = mutableListOf<PlaybackState>()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) {
                engine.state.value.let { if (it != states.lastOrNull()) states += it }
                engine.state.value is PlaybackState.Failed || panel.requestCount > 1
            }
            assertEquals(
                "it plays what came of it",
                listOf(PlaybackState.Playing, PlaybackState.Failed(PlaybackError.NETWORK)),
                states - PlaybackState.Preparing,
            )
            assertEquals(1, panel.requestCount)
        }
    }

    /** Too little came to tell what it is: the connection failed, not the format. */
    @Test
    fun aLiveCutShortBeforeItsTracksAreKnownIsAFailureOfTheNetwork() {
        val requests = cutShort(served = { it.copyOf(TS_PACKET * 2) }) { it.size > 1 }
        assertEquals(PlaybackState.Failed(PlaybackError.NETWORK), engine.state.value)
        assertEquals(1, requests.size)
    }

    /** Media3 opens a stream of a known length twice, once to tell how long it lasts. */
    @Test
    fun aLiveCutShortIsNotAskedAgainEvenWithALength() {
        val requests = cutShort(hasLength = true) { false }
        assertEquals(PlaybackState.Failed(PlaybackError.NETWORK), engine.state.value)
        assertTrue("${requests.size} requests", requests.size <= 2)
    }

    /** Plays a stream lost midway each time, until it fails or [isEnough] was asked, and gives what was. */
    private fun cutShort(
        hasLength: Boolean = false,
        served: (ByteArray) -> ByteArray = { it },
        isEnough: (List<mockwebserver3.RecordedRequest>) -> Boolean,
    ): List<mockwebserver3.RecordedRequest> {
        val stream = served(okHttp.newCall(Request.Builder().url(streams.playable.url).build()).execute().use { it.body.bytes() })
        val asked = CopyOnWriteArrayList<mockwebserver3.RecordedRequest>()
        MockWebServer().use { panel ->
            panel.dispatcher = object : Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                    asked += request
                    val body = Buffer().write(stream)
                    return MockResponse.Builder().addHeader("Content-Type", "video/mp2t")
                        .apply { if (hasLength) body(body) else chunkedBody(body, TS_PACKET) }
                        .onResponseBody(SocketEffect.CloseSocket()).build()
                }
            }
            panel.start()
            engine.prepare(PlaybackItem(panel.url("/stream.ts").toString()))
            engine.play()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed || (asked.isNotEmpty() && isEnough(asked)) }
        }
        return asked
    }

    /** A segment is a file of its own: the player asks for that one again, and nothing of it is seen. */
    @Test
    fun aSegmentCutShortIsAskedAgainWhileTheRestPlays() {
        val stream = TestStreams.hlsMuxed
        val segment = "${stream.path.substringBeforeLast('/')}/video/segment1.ts"
        val asked = CopyOnWriteArrayList<String>()
        MockWebServer().use { panel ->
            panel.dispatcher = object : Dispatcher() {
                private val whole = TestStreams.dispatcher()

                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    asked += path
                    return if (path == segment && asked.count { it == segment } == 1) TestStreams.lostMidway(segment) else whole.dispatch(request)
                }
            }
            panel.start()
            engine.prepare(PlaybackItem(panel.url(stream.path).toString()))
            engine.play()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) {
                engine.state.value is PlaybackState.Failed || asked.any { it.endsWith("/segment2.ts") }
            }
            assertEquals(PlaybackState.Playing, engine.state.value)
            assertEquals(2, asked.count { it == segment })
        }
    }

    @Test
    fun aStreamTypeWithoutItsMedia3ModuleFailsAsAFormatTheOtherEngineMayRead() {
        engine.prepare(streams.playable)
        engine.play()
        awaitRequestOf(streams.playable)

        engine.prepare(PlaybackItem(streams.url("/$SECRET_USER/manifest.mpd")))

        assertEquals(PlaybackState.Failed(PlaybackError.FORMAT), engine.state.value)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { players.single().playbackState == Player.STATE_IDLE }
        assertEquals(PlaybackState.Failed(PlaybackError.FORMAT), engine.state.value)
        engine.prepare(streams.otherPlayable)
        engine.play()
        awaitRequestOf(streams.otherPlayable)
    }

    @Test
    fun aMalformedPlaylistLineNeverReachesTheLogs() {
        ShadowLog.clear()
        MockWebServer().use { server ->
            // No GROUP-ID: Media3's parser fails and quotes the whole line, address included.
            val media = "#EXT-X-MEDIA:TYPE=AUDIO,URI=\"/$SECRET_USER/$SECRET_PASSWORD.m3u8\""
            server.enqueue(MockResponse(body = "#EXTM3U\n$media\n#EXT-X-STREAM-INF:BANDWIDTH=1000\nv.m3u8\n"))
            server.start()
            engine.prepare(PlaybackItem(server.url("/list.m3u8").toString()))
            engine.play()
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
        }
        val logged = logged()
        assertTrue("the failure's class is kept", "ParserException" in logged)
        assertFalse("a log carries a secret value", SECRET_USER in logged || SECRET_PASSWORD in logged)
    }

    @Test
    fun releaseFreesThePlayer() {
        engine.prepare(streams.playable)
        engine.release()
        assertEquals(1, players.size)
        assertTrue(players.single().isReleased)
        assertEquals(PlaybackState.Idle, engine.state.value)
    }

    private fun redirectTo(location: String) = MockResponse(code = 302, headers = headersOf("Location", location))

    private fun assertOnlyTheStreamHeadersOf(request: mockwebserver3.RecordedRequest) {
        assertEquals(listOf("ChannelAgent/1.0"), request.headers.values("User-Agent"))
        assertEquals(listOf("http://referer.test/"), request.headers.values("Referer"))
        listOf("Cookie", "X-Channel-Token").forEach { name ->
            assertTrue("$name sent outside the channel's origin", request.headers.values(name).isEmpty())
        }
    }

    private fun logged(): String =
        ShadowLog.getLogs().joinToString("\n") { log -> "${log.tag} ${log.msg} ${log.throwable?.stackTraceToString().orEmpty()}" }

    /** Lets [ms] pass, the main looper running meanwhile. */
    private fun waitFor(ms: Long) {
        val until = System.nanoTime() + ms * 1_000_000
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { System.nanoTime() >= until }
    }

    private fun awaitRequestOf(item: PlaybackItem): mockwebserver3.RecordedRequest {
        val path = item.url.substringAfter("127.0.0.1").substringAfter('/').let { "/$it" }
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { streams.requests.any { it.url.encodedPath == path } }
        return streams.requests.first { it.url.encodedPath == path }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val TS_PACKET = 188

        /** About what a portal takes to compose an address. */
        const val RESOLVING_MS = 300L
        val CHANNEL_HEADERS =
            mapOf(
                "User-Agent" to "ChannelAgent/1.0",
                "referer" to "http://referer.test/",
                "Cookie" to "session=fake-token",
                "X-Channel-Token" to "fake-token",
            )
        const val DEFAULT_USER_AGENT = "QorveL-test/0"
        const val SECRET_USER = "markeruser7f3a"
        const val SECRET_PASSWORD = "markerpass9c1e"
        const val SECRET_AGENT = "markeragent2b8d"
        const val SECRET_REFERER = "markerreferer5d0c"
    }
}
