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
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.RealPacePlayers
import io.github.zimbrel.qorvel.tv.player.media3.WatchedConnections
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
import mockwebserver3.MockWebServer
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
 * A line of qualities whose first stream falls silent, its connection left open, over the real engine and in real time: the screen
 * closes it, then plays the next quality, which plays well, never beside the connection that stalled. Fictive values only.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveQualitySwitchTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    /** Slower to give up on a silent read than the screen is to see the stall. */
    private val okHttp = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val realPace = RealPacePlayers()
    private val gate = StreamGate()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val server = MockWebServer()
    private lateinit var connections: WatchedConnections
    private var engine: PlaybackEngine<Surface>? = null

    /** The qualities asked, and the connections still open to the server as each address was composed. */
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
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
    fun aQualityThatFallsSilentGoesOnWithTheNextOneStreamAtATime() {
        val (silent, sound) = TestStreams.ts
        server.dispatcher = TestStreams.stallingDispatcher(silent, TestStreams.Stall.SILENT)
        server.start(InetAddress.getLoopbackAddress(), 0)
        connections = WatchedConnections(server.port)
        val line = ListedSample(1, "Un", "FR", null)
        val source = LiveSource(
            itemOf = { quality ->
                // As the app does: no address is asked beside a stream that is still open.
                runInterruptible(Dispatchers.IO) {
                    gate.awaitClosed()
                    Thread.sleep(SEEN_CLOSED_MS)
                }
                asked += quality.key
                openAtAddress += connections.openNow()
                PlaybackItem(connections.url(if (quality == line.channel) silent.path else sound.path))
            },
            onAir = { _, _ -> flowOf(OnAir.NOTHING) },
            clock = Clock.System,
            renderLevel = flowOf(RenderLevel.STANDARD),
            engine = { Media3PlaybackEngine(it, okHttp, "QorveL-Test/1.0", gate = gate, playerFactory = { player -> realPace.create(player) }).also { engine = it } },
            watched = NOTHING_WATCHED,
        )
        val wanted = MutableStateFlow(openLive(line.channel))
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme { LiveScreen(listsOf(listOf(line), channels = { withQualities(it, 1) }), ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}) }
            }
        }
        compose.waitForIdle()

        var saidSwitched = false
        runUntil(TIMEOUT_MS) {
            saidSwitched = saidSwitched || isShown("Basculé sur HD")
            asked.size >= 2
        }
        val switched = System.nanoTime()
        // Stopped before its address was asked, then given the next one: its count starts again.
        runUntil(PICTURE_MS) { engine?.state?.value != PlaybackState.Idle }
        runUntil(PICTURE_MS) {
            saidSwitched = saidSwitched || isShown("Basculé sur HD")
            (engine?.delivered()?.frames ?: 0) > 0
        }
        assertEquals(listOf("1", "1-HD"), asked)
        assertEquals(Channel("s", "1-HD"), wanted.value.variant)
        assertTrue("said", saidSwitched)
        assertTrue("picture in ${(System.nanoTime() - switched) / 1_000_000} ms", (engine?.delivered()?.frames ?: 0) > 0)
        assertEquals("connections open as the next address was asked", 0, openAtAddress[1])
        assertEquals("streams open at once, as the server saw them", 1, connections.most())

        activity.get().setContent {}
        compose.waitForIdle()
        runUntil(TIMEOUT_MS) { connections.openNow() == 0 }
    }

    private fun isShown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun runUntil(timeoutMs: Long, done: () -> Boolean) = runInRealTime(compose, timeoutMs, done)

    private companion object {
        /** The picture of the first quality, then a stall seen 8 seconds on. */
        const val TIMEOUT_MS = 30_000L

        /** What the picture of the next quality may take once its address is asked. */
        const val PICTURE_MS = 10_000L

        /** Longer than a connection closed by the app takes to be seen closed by its server. */
        const val SEEN_CLOSED_MS = 100L
    }
}
