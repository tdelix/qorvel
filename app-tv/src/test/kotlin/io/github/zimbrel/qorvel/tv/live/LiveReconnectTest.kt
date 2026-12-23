package io.github.zimbrel.qorvel.tv.live

import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.media3.common.util.UnstableApi
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.RealPacePlayers
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import java.net.InetAddress
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runInterruptible
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A stream whose server stops giving anything, its connection left open, over the real engine and in real time: the screen sees it,
 * says it, closes the stream, then opens the channel again, never beside the connection that stalled. Fictive values only.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveReconnectTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    /** Slower to give up on a silent read than the screen is to see the stall: Media3 would ask for the stream again by itself first. */
    private val okHttp = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val realPace = RealPacePlayers()
    private val gate = StreamGate()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val server = MockWebServer()
    private lateinit var connections: WatchedConnections
    private var engine: PlaybackEngine<Surface>? = null

    /** For each address composed, the connections still open to the server of the streams. */
    private val openAtAddress: MutableList<Int> = Collections.synchronizedList(mutableListOf())

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
        realPace.close()
        if (::connections.isInitialized) connections.close()
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    @Test
    fun aTsStreamThatFallsSilentIsOpenedAgain() = reconnects(TestStreams.ts.first(), TestStreams.Stall.SILENT)

    @Test
    fun anHlsStreamThatFallsSilentIsOpenedAgain() = reconnects(TestStreams.hls.first(), TestStreams.Stall.SILENT)

    /** A server that goes on sending a little, none of it a picture, as one of a provider was seen doing. */
    @Test
    fun aStreamThatTricklesWithoutPicturesIsOpenedAgain() = reconnects(TestStreams.ts.first(), TestStreams.Stall.TRICKLE)

    /** A server that drops the stream: the screen asks for its address anew and says it, the engine asks for nothing by itself. */
    @Test
    fun aStreamLostWhileItPlaysIsOpenedAgainAtANewAddress() {
        val stream = TestStreams.ts.first()
        val addresses: MutableList<String?> = Collections.synchronizedList(mutableListOf())
        reconnects(stream, object : Dispatcher() {
            private val whole = TestStreams.dispatcher()

            override fun dispatch(request: RecordedRequest): MockResponse {
                addresses += request.url.queryParameter("address")
                return if (addresses.size == 1) TestStreams.lostMidway(stream.path) else whole.dispatch(request)
            }
        })
        assertEquals("the addresses requested first", listOf("1", "2"), addresses.take(2))
    }

    /**
     * A server that gives half of what is watched: the little loaded before the start runs out at once, the channel waits for more, then
     * goes on. Neither taken for a stall nor opened again.
     */
    @Test
    fun aStreamThatDoesNotKeepUpWaitsWithoutBeingOpenedAgain() {
        server.dispatcher = TestStreams.pacedDispatcher(speed = 0.5)
        server.start(InetAddress.getLoopbackAddress(), 0)
        connections = WatchedConnections(server.port)
        show(TestStreams.ts.first())

        val start = System.nanoTime()
        val states = mutableListOf<PlaybackState>()
        val times = mutableListOf<Long>()
        var saidReconnecting = false
        runUntil(TIMEOUT_MS) {
            engine?.state?.value?.let {
                if (it != states.lastOrNull()) {
                    states += it
                    times += (System.nanoTime() - start) / 1_000_000
                }
            }
            saidReconnecting = saidReconnecting || isShown("Reconnexion…")
            states.count { it == PlaybackState.Playing } >= 2
        }
        assertEquals(
            "$states at $times ms", listOf(PlaybackState.Playing, PlaybackState.Preparing, PlaybackState.Playing), states.dropWhile { it != PlaybackState.Playing },
        )
        assertEquals("addresses asked for", 1, openAtAddress.size)
        assertEquals("connections opened", 1, connections.openedSoFar())
        assertTrue("said nothing of a reconnection", !saidReconnecting)
    }

    private fun reconnects(stream: TestStream, stall: TestStreams.Stall) = reconnects(stream, TestStreams.stallingDispatcher(stream, stall))

    private fun reconnects(stream: TestStream, breaking: Dispatcher) {
        server.dispatcher = breaking
        server.start(InetAddress.getLoopbackAddress(), 0)
        connections = WatchedConnections(server.port)
        show(stream)

        var saidReconnecting = false
        runUntil(TIMEOUT_MS) {
            saidReconnecting = saidReconnecting || isShown("Reconnexion…")
            openAtAddress.size >= 2
        }
        val reopened = System.nanoTime()
        // Stopped before the address was asked, then given the new one: its count starts again.
        runUntil(PICTURE_BACK_MS) { engine?.state?.value != PlaybackState.Idle }
        runUntil(PICTURE_BACK_MS) { (engine?.delivered()?.frames ?: 0) > 0 }
        assertTrue("said before the picture came back", saidReconnecting || isShown("Reconnexion…"))
        assertTrue("picture back in ${(System.nanoTime() - reopened) / 1_000_000} ms", (engine?.delivered()?.frames ?: 0) > 0)
        assertEquals("connections open as the address was asked again", 0, openAtAddress[1])
        if (stream.kind == TestStream.Kind.TS) assertTrue("streams open at once, as the server saw them", connections.most() <= 1)

        activity.get().setContent {}
        compose.waitForIdle()
        runUntil(TIMEOUT_MS) { connections.openNow() == 0 }
    }

    private fun show(stream: TestStream) {
        val channel = ListedSample(1, "Un", "FR", null)
        val source = LiveSource(
            itemOf = {
                // As the app does: no address is asked beside a stream that is still open.
                runInterruptible(Dispatchers.IO) {
                    gate.awaitClosed()
                    Thread.sleep(SEEN_CLOSED_MS)
                }
                openAtAddress += connections.openNow()
                PlaybackItem("${connections.url(stream.path)}?address=${openAtAddress.size}")
            },
            onAir = { _, _ -> flowOf(OnAir.NOTHING) },
            clock = Clock.System,
            renderLevel = flowOf(RenderLevel.STANDARD),
            engine = { Media3PlaybackEngine(it, okHttp, "QorveL-Test/1.0", gate = gate, playerFactory = { player -> realPace.create(player, liveLoadControl()) }).also { engine = it } },
            watched = NOTHING_WATCHED,
        )
        val wanted = MutableStateFlow(openLive(channel.channel))
        activity.get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { LiveScreen(listsOf(listOf(channel)), ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}) } }
        }
        compose.waitForIdle()
    }

    private fun isShown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun runUntil(timeoutMs: Long, done: () -> Boolean) = runInRealTime(compose, timeoutMs, done)

    private companion object {
        /** The picture of the first try, then a stall seen 8 seconds on. */
        const val TIMEOUT_MS = 30_000L

        /** What the picture may take to come back once the channel is opened again. */
        const val PICTURE_BACK_MS = 15_000L

        /** Longer than a connection closed by the app takes to be seen closed by its server. */
        const val SEEN_CLOSED_MS = 100L
    }
}
