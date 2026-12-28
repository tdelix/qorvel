package io.github.zimbrel.qorvel.tv.live

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.media3.common.util.UnstableApi
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.ChannelListScreen
import io.github.zimbrel.qorvel.tv.channels.ChannelListSource
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.NOTHING_CHANGES
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.openChannelList
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.media3.CountingPanel
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.RealPacePlayers
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import java.util.Collections
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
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
 * The window above the list and the whole screen over the real engine and a panel that counts the streams of the account: OK on one row
 * after the other, fast, never holds two streams, and the window gives its stream to the whole screen as it is. The list is wired to the
 * live screen as the app does it. Fictive values only.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class InsetStreamsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val streams = LocalStreamServer()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val gate = StreamGate()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()

    /** The channels whose address was composed, as a portal sees them. */
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val channels = (1..10).map { ListedSample(it, "Chaîne $it", "FR", null) }

    /** What plays, null until a first OK; whether it has the whole screen. */
    private var wanted by mutableStateOf<MutableStateFlow<LiveState<Channel>>?>(null)
    private var isFullScreen by mutableStateOf(false)

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
        realPace.close()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun show(panel: CountingPanel) {
        val live = LiveSource(
            itemOf = { channel ->
                // As the app does: no address is asked beside a stream that is still open.
                runInterruptible(Dispatchers.IO) { gate.awaitClosed() }
                asked += channel.key
                PlaybackItem(panel.url(path(channel.key)))
            },
            onAir = { _, _ -> flowOf(OnAir.NOTHING) },
            clock = Clock.System,
            renderLevel = flowOf(RenderLevel.STANDARD),
            engine = { Media3PlaybackEngine(it, okHttp, "QorveL-Test/1.0", gate = gate, playerFactory = { player -> realPace.create(player) }) },
            watched = NOTHING_WATCHED,
        )
        val list = ChannelListSource(
            onAir = { _, _ -> flowOf(OnAir.NOTHING) },
            programmes = { _, _ -> emptyFlow() },
            logoUrl = { null },
            logos = { FakeLogoLoader() },
            clock = Clock.System,
            renderLevel = flowOf(RenderLevel.STANDARD),
            organizer = NOTHING_CHANGES,
        )
        val lists = listsOf(channels)
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    Box {
                        val plays = wanted?.let { it.collectAsState().value }
                        wanted?.let { LiveScreen(lists, ChannelRanking.COUNTRY, it, live, onList = { isFullScreen = false }, onLeave = {}, inset = LIST_INSET.takeIf { !isFullScreen }) }
                        if (!isFullScreen) {
                            ChannelListScreen(
                                lists, openChannelList(channels.first().channel, ChannelRanking.COUNTRY), list,
                                onPlay = { channel, group ->
                                    val playing = wanted
                                    if (playing == null) wanted = MutableStateFlow(openLive(channel, group)) else playing.value = openLive(channel, group)
                                },
                                onClose = {},
                                inset = LIST_INSET,
                                shown = plays?.let { InsetShows(it.channel, null) },
                                onFullScreen = { isFullScreen = true },
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun press(vararg keys: List<Key>) {
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { keys.forEach { it.forEach { key -> pressKey(key) } } }
        compose.waitForIdle()
    }

    /** Runs the main looper and the frames of the screen, whose coroutines go on there, until [done]. */
    private fun runUntil(done: () -> Boolean) = runInRealTime(compose, TIMEOUT_MS, done)

    private fun waitFor(ms: Long) {
        val until = System.nanoTime() + ms * 1_000_000
        runUntil { System.nanoTime() >= until }
    }

    @Test
    fun okOnRowAfterRowNeverHoldsTwoStreamsAndTheWholeScreenTakesTheOneOfTheWindow() {
        val stream = okHttp.newCall(Request.Builder().url(streams.playable.url).build()).execute().use { it.body.bytes() }
        CountingPanel(stream).use { panel ->
            show(panel)
            waitFor(SETTLING_MS)
            assertEquals("nothing is asked before OK", 0, panel.asked.size)

            press(OK)
            awaitLast(panel, "1")

            // Ten rows, OK on each at once: only the last one is to play.
            press(*Array(9) { NEXT })
            awaitLast(panel, "10")

            // OK on each, the one before open: each is closed before the next.
            for (key in listOf("1", "2", "3")) {
                press(NEXT)
                awaitLast(panel, key)
            }
            val before = panel.asked.size
            // The second OK: the same stream on the whole screen.
            press(OK)
            runUntil { isFullScreen }
            waitFor(SETTLING_MS)
            assertEquals("no other stream for the whole screen", listOf(path("3")), panel.asked.drop(before - 1).distinct())

            activity.get().setContent {}
            compose.waitForIdle()
            runUntil { panel.openNow() == 0 }
            assertEquals("streams open at once, as the panel saw them", 1, panel.most())
            assertEquals("the last one asked of the panel", path("3"), panel.asked.last())
            assertEquals("the last address asked", "3", asked.last())
        }
    }

    private fun path(key: String) = "/live/fictive-user/fictive-pass/$key.ts"

    /**
     * Waits for the stream of [key] to be the last one asked of [panel], and for no other to follow it. The panel sends a trickle
     * after its first bytes, which the screen sees stall in 8 s and opens again: the same stream, no other.
     */
    private fun awaitLast(panel: CountingPanel, key: String) {
        runUntil { panel.asked.lastOrNull() == path(key) }
        val count = panel.asked.size
        waitFor(SETTLING_MS)
        assertEquals("nothing else asked after $key: ${panel.asked}", listOf(path(key)), panel.asked.drop(count - 1).distinct())
        assertTrue("asked again once at most: ${panel.asked}", panel.asked.size - count <= 1)
    }

    private companion object {
        val OK = listOf(Key.DirectionCenter)

        /** Down, then OK. */
        val NEXT = listOf(Key.DirectionDown, Key.DirectionCenter)

        const val TIMEOUT_MS = 20_000L

        /** Longer than the pacer spaces two streams of a server. */
        const val SETTLING_MS = 600L
    }
}
