package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * What a movie its panel sends on to another server costs both of them: the panel is asked once for a play, unless the address it gave is no
 * longer good. Both are behind one relay, which counts the connections as a provider would. Fictive values only.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class MovieRedirectTest {
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val asked = CopyOnWriteArrayList<String>()
    private val given = AtomicInteger()

    /** The last address given that is no longer good. */
    @Volatile
    private var lastExpired = 0

    /** Whether the answers of the file are lost midway. */
    @Volatile
    private var isCut = false

    /** Too slow for the whole movie to be loaded: a part further is to be asked for. */
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == PANEL) {
                    asked += "panel"
                    return MockResponse(code = 302, headers = headersOf("Location", nextAddress()))
                }
                val address = request.url.queryParameter("t")!!.toInt()
                asked += "file $address"
                if (address <= lastExpired) return MockResponse(code = 403)
                val answer = TestStreams.inParts(TestStreams.longTs.path, request.headers["Range"]).newBuilder().throttleBody(BYTES_PER_PERIOD, PERIOD_MS, TimeUnit.MILLISECONDS)
                if (isCut) answer.onResponseBody(SocketEffect.CloseSocket())
                return answer.build()
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val connections = WatchedConnections(server.port)
    private val engine = Media3PlaybackEngine(ApplicationProvider.getApplicationContext(), okHttp, "QorveL-test/0", playerFactory = { realPace.create(it) })

    @After
    fun tearDown() {
        engine.release()
        realPace.close()
        connections.close()
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun nextAddress(): String = connections.url("/file.ts?t=${given.incrementAndGet()}")

    /** Another name than that of the file: a connection to one serves not the other. */
    private fun play(startMs: Long = 0) {
        engine.prepare(PlaybackItem(connections.url(PANEL).replace("127.0.0.1", "localhost"), isRecording = true, isMovable = true, startMs = startMs))
        engine.play()
        await { engine.state.value == PlaybackState.Playing && engine.isSeekable != null }
    }

    private fun await(done: () -> Boolean) = RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { done() }

    private fun moveTo(positionMs: Long) {
        asked.clear()
        engine.seekTo(positionMs)
        await { engine.state.value == PlaybackState.Playing && engine.positionMs > positionMs && asked.isNotEmpty() }
    }

    private fun askedBy(what: () -> Unit): List<String> {
        what()
        return asked.toList()
    }

    private fun assertOneAtATime() {
        assertEquals("one connection at a time, as the provider saw them", 1, connections.most())
        assertTrue("open now: ${connections.openNow()}", connections.openNow() <= 1)
    }

    /** Its beginning, its end, which tells how long it is, then its beginning again. */
    @Test
    fun aMovieOpenedInThreePartsAsksItsPanelOnce() {
        play()
        assertEquals(listOf("panel", "file 1", "file 1", "file 1"), asked)
        assertOneAtATime()
    }

    @Test
    fun aMoveAsksTheServerOfTheFileAlone() {
        play()
        moveTo(FAR_MS)
        assertEquals(setOf("file 1"), asked.toSet())
        assertOneAtATime()
    }

    @Test
    fun aMoveOnceTheAddressHasExpiredAsksThePanelForAnother() {
        play()
        lastExpired = 1
        moveTo(FAR_MS)
        assertEquals(listOf("file 1", "panel", "file 2"), asked.take(3))
        // The place is looked for in several parts, as in any movie of this kind.
        val next = asked.drop(3) + askedBy { moveTo(FURTHER_MS) }
        assertTrue("$next", next.size >= 2)
        assertEquals("each through the panel from then on", next.indices.map { if (it % 2 == 0) "panel" else "file ${3 + it / 2}" }, next)
        assertOneAtATime()
    }

    /** The address expires, and the connection that was open is lost: the movie goes on. */
    @Test
    fun aMovieWhoseAddressExpiresMidwayPlaysOn() {
        play()
        isCut = true
        moveTo(FAR_MS)
        lastExpired = 1
        isCut = false
        asked.clear()
        await { asked.size >= 3 }
        val received = engine.delivered().bytes
        await { engine.delivered().bytes > received + BYTES_PER_PERIOD }
        assertEquals(listOf("file 1", "panel", "file 2"), asked)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertOneAtATime()
    }

    /** As after a refresh of its source: what the panel gave before is not asked any more. */
    @Test
    fun aMovieStoppedThenPlayedAgainStartsFromItsPanel() {
        play()
        engine.stop()
        await { connections.openNow() == 0 }
        asked.clear()
        play(startMs = FAR_MS)
        assertEquals("panel", asked.first())
        assertEquals("asked once", 1, asked.count { it == "panel" })
        assertTrue("$asked", "file 1" !in asked)
        assertOneAtATime()
    }

    private companion object {
        const val PANEL = "/movie.ts"
        const val TIMEOUT_MS = 20_000L
        const val FAR_MS = 200_000L
        const val FURTHER_MS = 300_000L

        /** The movie is about 5 MB for 330 s: some sixty times the pace it is watched at. */
        const val BYTES_PER_PERIOD = 50_000L
        const val PERIOD_MS = 50L
    }
}
