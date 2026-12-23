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
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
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
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The same channel of two sources, each on its server, over the real engine and in real time: the first one falls, its stream is closed, then the second one plays, once someone said
 * they are one and not before. Fictive values only.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveStandInSwitchTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val okHttp = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val realPace = RealPacePlayers()
    private val gate = StreamGate()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val servers = List(2) { MockWebServer() }
    private var watched: List<WatchedConnections> = emptyList()
    private var engine: PlaybackEngine<Surface>? = null

    private val first = ListedSample(1, "Un", "FR", null, source = "s")
    private val second = ListedSample(2, "Un", "FR", null, source = "t")
    private val wanted = MutableStateFlow(openLive(first.channel))

    /** The sources asked, with the connections open to both servers as each address was composed, and when. */
    private val asked: MutableList<Triple<String, Int, Long>> = Collections.synchronizedList(mutableListOf())

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
        realPace.close()
        watched.forEach { it.close() }
        servers.forEach { it.close() }
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun show(variants: List<ChannelVariant>) {
        val (silent, sound) = TestStreams.ts
        servers[0].dispatcher = TestStreams.stallingDispatcher(silent, TestStreams.Stall.SILENT)
        servers[1].dispatcher = TestStreams.pacedDispatcher(speed = 2.0)
        servers.forEach { it.start(InetAddress.getLoopbackAddress(), 0) }
        watched = servers.map { WatchedConnections(it.port) }
        val source = LiveSource(
            itemOf = { channel ->
                // As the app does: no address is asked beside a stream that is still open.
                runInterruptible(Dispatchers.IO) {
                    gate.awaitClosed()
                    Thread.sleep(SEEN_CLOSED_MS)
                }
                asked += Triple(channel.sourceId, watched.sumOf { it.openNow() }, System.nanoTime())
                PlaybackItem(if (channel == first.channel) watched[0].url(silent.path) else watched[1].url(sound.path))
            },
            onAir = { _, _ -> flowOf(OnAir.NOTHING) },
            clock = Clock.System,
            renderLevel = flowOf(RenderLevel.STANDARD),
            engine = { Media3PlaybackEngine(it, okHttp, "QorveL-Test/1.0", gate = gate, playerFactory = { player -> realPace.create(player) }).also { engine = it } },
            watched = NOTHING_WATCHED,
            variants = flowOf(variants),
        )
        activity.get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { LiveScreen(listsOf(listOf(first, second)), ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}) } }
        }
        compose.waitForIdle()
    }

    @Test
    fun aStreamThatFallsGoesOnWithTheOtherSourceInLessThanTenSeconds() {
        show(listOf(ChannelVariant("v", listOf(first.channel, second.channel))))
        // The last new picture of the first one.
        var frames = 0L
        var fell = System.nanoTime()
        runUntil(TIMEOUT_MS) {
            val now = engine?.delivered()?.frames ?: 0
            if (asked.size < 2 && now != frames) {
                frames = now
                fell = System.nanoTime()
            }
            asked.size >= 2
        }
        assertTrue("the first one played", frames > 0)
        // Stopped before its address was asked, then given the next one: its count starts again.
        runUntil(PICTURE_MS) { engine?.state?.value != PlaybackState.Idle }
        runUntil(PICTURE_MS) { (engine?.delivered()?.frames ?: 0) > 0 }
        val took = (System.nanoTime() - fell) / 1_000_000

        assertEquals(listOf("s", "t"), asked.map { it.first })
        assertEquals("the line stays the one watched", first.channel to second.channel, wanted.value.channel to wanted.value.variant)
        assertEquals("connections open as the next address was asked", 0, asked[1].second)
        assertEquals("streams asked of each server", listOf(1, 1), watched.map { it.openedSoFar() })
        assertEquals("the second one goes on", 1, watched[1].openNow())
        assertEquals("the first one is closed", 0, watched[0].openNow())
        assertTrue("a picture again $took ms after the last one", took < 10_000)
    }

    /** Two channels of the same name, and nothing more until someone says so. */
    @Test
    fun nothingGoesToTheOtherSourceBeforeItIsAccepted() {
        show(emptyList())
        runUntil(TIMEOUT_MS) { asked.size >= 2 }
        assertEquals(listOf("s", "s"), asked.map { it.first })
        assertNull(wanted.value.variant)
        assertEquals(0, watched[1].openedSoFar())
        assertTrue(compose.onAllNodes(hasText("Basculé", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    private fun runUntil(timeoutMs: Long, done: () -> Boolean) = runInRealTime(compose, timeoutMs, done)

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val PICTURE_MS = 10_000L

        /** Longer than a connection closed by the app takes to be seen closed by its server. */
        const val SEEN_CLOSED_MS = 100L
    }
}
