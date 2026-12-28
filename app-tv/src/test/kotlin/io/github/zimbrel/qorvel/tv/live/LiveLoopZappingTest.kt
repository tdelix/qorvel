package io.github.zimbrel.qorvel.tv.live

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.media3.common.util.UnstableApi
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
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
 * Zapping round a group over the real engine and a panel that counts the streams of the account: a panel may bar an account that
 * holds two, even for an instant, and sees every address asked of it. Fictive values only.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveLoopZappingTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val streams = LocalStreamServer()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val gate = StreamGate()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()

    /** The channels whose address was composed, as a portal sees them. */
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Three channels in France, the group the zap goes round, and one in Belgium. */
    private val channels = listOf(
        ListedSample(1, "Un", "FR", null), ListedSample(2, "Deux", "FR", null), ListedSample(3, "Trois", "FR", null), ListedSample(4, "Quatre", "BE", null),
    )

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
        realPace.close()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun show(panel: CountingPanel, lists: ChannelLists = listsOf(channels), first: LiveState<Channel> = openLive(channels.first().channel)) {
        val source = LiveSource(
            itemOf = { channel ->
                // As the app does: no address is asked beside a stream that is still open.
                runInterruptible(Dispatchers.IO) { gate.awaitClosed() }
                asked += channel.key
                PlaybackItem(panel.url("/live/fictive-user/fictive-pass/${channel.key}.ts"))
            },
            onAir = { _, _ -> flowOf(OnAir.NOTHING) },
            clock = Clock.System,
            renderLevel = flowOf(RenderLevel.STANDARD),
            engine = { Media3PlaybackEngine(it, okHttp, "QorveL-Test/1.0", gate = gate, playerFactory = { player -> realPace.create(player, liveLoadControl()) }) },
            watched = NOTHING_WATCHED,
        )
        val wanted = MutableStateFlow(first)
        activity.get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { LiveScreen(lists, ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}) } }
        }
        compose.waitForIdle()
    }

    private fun zap(times: Int = 1) {
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { repeat(times) { pressKey(Key.ChannelUp) } }
        compose.waitForIdle()
    }

    /** Runs the main looper and the frames of the screen, whose coroutines go on there, until [done]. */
    private fun runUntil(done: () -> Boolean) = runInRealTime(compose, TIMEOUT_MS, done)

    /** Lets [ms] pass, the screen running meanwhile. */
    private fun waitFor(ms: Long) {
        val until = System.nanoTime() + ms * 1_000_000
        runUntil { System.nanoTime() >= until }
    }

    @Test
    fun zappingRoundAGroupNeverHoldsTwoStreamsAndEndsOnTheLastChannel() {
        val stream = okHttp.newCall(Request.Builder().url(streams.playable.url).build()).execute().use { it.body.bytes() }
        CountingPanel(stream).use { panel ->
            show(panel)
            awaitLast(panel, "1")

            // Ten presses at once, more than three rounds: they end on the channel after the first.
            zap(times = 10)
            awaitLast(panel, "2")

            // One at a time, each once the stream before is open, round the group again.
            for (key in listOf("3", "1", "2", "3")) {
                zap()
                awaitLast(panel, key)
            }
            // The screen gone, its engine lets its stream go.
            activity.get().setContent {}
            compose.waitForIdle()
            runUntil { panel.openNow() == 0 }

            assertEquals("addresses of the group alone", setOf("1", "2", "3"), asked.toSet())
            assertEquals("streams of the group alone", setOf("1", "2", "3").map(::path).toSet(), panel.asked.toSet())
            assertEquals("streams open at once, as the panel saw them", 1, panel.most())
            val starts = panel.starts()
            assertTrue("streams spaced: $starts", starts.zipWithNext().all { (before, after) -> after - before >= SPACED_MS })
        }
    }

    /** In a playlist, by the zap and by its numbers: the channel gone is never asked for, nor one of the list, and one stream is open at a time. */
    @Test
    fun aPlaylistNeverHoldsTwoStreamsNorLeavesItsChannels() {
        val stream = okHttp.newCall(Request.Builder().url(streams.playable.url).build()).execute().use { it.body.bytes() }
        fun line(number: Int, key: String, isMissing: Boolean = false) = Channel("s", key).let { PlaylistChannel(it, number, null, listOf(it), isMissing) }
        val evening = EffectivePlaylist("evening", "Evening", listOf(line(7, "4"), line(8, "gone", isMissing = true), line(9, "1")))
        CountingPanel(stream).use { panel ->
            show(panel, listsOf(channels, playlists = listOf(evening)), openLive(Channel("s", "4"), evening.key))
            awaitLast(panel, "4")
            for (key in listOf("1", "4", "1")) {
                zap()
                awaitLast(panel, key)
            }
            // 7 is channel 4 here; 8 is gone, and 2 is a number of the list alone.
            type(7)
            awaitLast(panel, "4")
            for (absent in listOf(8, 2)) {
                type(absent)
                compose.onNodeWithTag(NUMBER_ENTRY_TAG).assert(hasText("Aucune chaîne n° $absent"))
                awaitLast(panel, "4")
            }
            activity.get().setContent {}
            compose.waitForIdle()
            runUntil { panel.openNow() == 0 }

            assertEquals(listOf("4", "1", "4", "1", "4"), asked.distinctAdjacent())
            assertEquals("streams open at once, as the panel saw them", 1, panel.most())
        }
    }

    private fun type(digit: Int) {
        for (key in listOf(Key(RemoteKeys.DIGITS[digit]), Key.DirectionCenter)) {
            compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(key) }
            compose.waitForIdle()
        }
    }

    /** Over the live, the panel of the qualities opened, the remote moved by [moves], then OK. */
    private fun chooseQuality(moves: List<Key> = emptyList()) {
        // One after the other, as a hand does: the panel is drawn between two presses. A long OK opens the panel.
        (listOf(Key.DirectionCenter to 700L) + moves.map { it to 0L } + (Key.DirectionCenter to 0L)).forEach { (key, held) ->
            compose.onNodeWithTag(PLAYER_TAG).performKeyInput { if (held > 0) pressKey(key, pressDurationMillis = held) else pressKey(key) }
            compose.waitForIdle()
        }
    }

    /** The quality chosen replaces the one playing, closed first: never two streams, and the zap goes from line to line. */
    @Test
    fun aQualityChosenNeverHoldsTwoStreamsAndTheZapSkipsTheOtherQualities() {
        val stream = okHttp.newCall(Request.Builder().url(streams.playable.url).build()).execute().use { it.body.bytes() }
        // A quality that stalled would go on with the next by itself: this one keeps flowing.
        CountingPanel(stream, CountingPanel.STEADY_PACKETS).use { panel ->
            show(panel, listsOf(channels) { withQualities(it, 1) })
            awaitLast(panel, "1")
            chooseQuality(listOf(Key.DirectionDown))
            awaitLast(panel, "1-HD")
            chooseQuality(listOf(Key.DirectionDown))
            awaitLast(panel, "1-SD")
            chooseQuality(listOf(Key.DirectionUp, Key.DirectionUp))
            awaitLast(panel, "1")
            for (key in listOf("2", "3", "1")) {
                zap()
                awaitLast(panel, key)
            }
            activity.get().setContent {}
            compose.waitForIdle()
            runUntil { panel.openNow() == 0 }

            assertEquals("each quality asked when chosen, the line alone at the zap", listOf("1", "1-HD", "1-SD", "1", "2", "3", "1"), asked.distinctAdjacent())
            assertEquals("streams open at once, as the panel saw them", 1, panel.most())
        }
    }

    /** The same address asked again in a row is a reconnection of a stream that stalled, not another one. */
    private fun List<String>.distinctAdjacent(): List<String> = synchronized(this) { filterIndexed { index, it -> index == 0 || it != this[index - 1] } }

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
        const val TIMEOUT_MS = 20_000L

        /** Longer than the pacer spaces two streams of a server. */
        const val SETTLING_MS = 600L

        /** The spacing of the pacer, less what a request takes to reach the panel. */
        const val SPACED_MS = 200L
    }
}
