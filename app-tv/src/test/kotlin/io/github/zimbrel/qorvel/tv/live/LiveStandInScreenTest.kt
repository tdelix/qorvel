package io.github.zimbrel.qorvel.tv.live

import android.os.Looper
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A live opened on the channel that played in place of its line, as after the movies or once the app was left. Over a fake engine; fictive values only. */
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveStandInScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val line = ListedSample(1, "Un", "FR", null, source = "s")

    /** Of three qualities, the best first. */
    private val other = ListedSample(2, "Un", "FR", null, source = "t")
    private val otherHd = Channel("t", "2-HD")
    private val same = ChannelVariant("v", listOf(line.channel, other.channel))
    private val asked = mutableListOf<Channel>()
    private lateinit var source: LiveSource
    private lateinit var engine: FakePlaybackEngine<Surface>
    private lateinit var wanted: MutableStateFlow<LiveState<Channel>>

    private fun open(on: Channel?, variants: Flow<List<ChannelVariant>>, samples: List<ListedSample> = listOf(line, other), rated: ((Channel) -> RatedProgramme)? = null, passes: MutableList<String>? = null) {
        source = LiveSource(
            itemOf = { asked += it; PlaybackItem("http://stream.invalid/${it.key}") },
            onAir = { _, _ -> flowOf(OnAir.NOTHING) },
            clock = Clock.System,
            renderLevel = flowOf(RenderLevel.STANDARD),
            engine = { FakePlaybackEngine<Surface>().also { engine = it } },
            watched = NOTHING_WATCHED,
            variants = variants,
            sourceNames = flowOf(mapOf("s" to "Lumen", "t" to "Orage")),
            cap = rated?.let { of -> capOf(flowOf()).let { RatingCap(it.profileId, it.age, { channel, _ -> flowOf(of(channel)) }, it.pin) } },
        )
        show(on, listsOf(samples, channels = { if (other in samples) withQualities(it, 2, "t") else it }).let { if (passes == null) it else it.watched(passes) })
    }

    /** These lists, telling [passes] of each time the screens go through their channels, by what does. */
    private fun ChannelLists.watched(passes: MutableList<String>): ChannelLists {
        val its = channels
        fun <T> T.seen(): T = also { if (Looper.myLooper() == Looper.getMainLooper()) passes += Throwable().stackTrace.first { call -> "LiveStandInScreenTest" !in call.className }.toString() }
        val watched = object : Map<Channel, EffectiveChannel> by its {
            override val entries get() = its.entries.seen()
            override val keys get() = its.keys.seen()
            override val values get() = its.values.seen()
        }
        return ChannelLists(watched, ChannelRanking.entries.associateWith { of(it) }, isCurrent, showsNumbers)
    }

    /** A live screen of its own over [source]. */
    private fun show(on: Channel?, lists: ChannelLists = listsOf(listOf(line, other))) = show(on, MutableStateFlow(lists))

    private fun show(on: Channel?, lists: MutableStateFlow<ChannelLists>) {
        wanted = MutableStateFlow(openLive(line.channel).copy(variant = on))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { LiveScreen(lists.collectAsState().value, ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}) } }
        }
        compose.waitForIdle()
    }

    /** What was accepted is read from the device: the list of nothing before that says nothing. */
    @Test
    fun itPlaysAgainOnceItIsKnownToBeTheSame() {
        open(otherHd, flow { delay(1.seconds); emit(listOf(same)) })
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitUntil(5_000) { asked.isNotEmpty() }
        assertEquals(listOf(otherHd), asked)
    }

    /** With a list for each source, that of the other one may come after: it is waited for, and not taken for one that lost its channel. */
    @Test
    fun theOtherSourceIsWaitedForWhileItsListIsStillToCome() {
        val mine = listsOf(listOf(line))
        val theirs = listsOf(listOf(other)).among("t", emptyMap())
        val lists = MutableStateFlow(mine.among("s", emptyMap(), awaited = setOf("t")))
        open(on = null, flowOf(listOf(same)), samples = listOf(line))
        asked.clear()
        show(other.channel, lists)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals(emptyList<Channel>(), asked)
        lists.value = mine.among("s", mapOf("t" to theirs))
        compose.waitUntil(5_000) { asked.isNotEmpty() }
        assertEquals(listOf(other.channel), asked)
        assertEquals("the line stays the one watched", line.channel, wanted.value.channel)
    }

    /** Hidden, or for adults and locked again: it is not in the list any more. */
    @Test
    fun theLinePlaysWhereItIsNoLongerShown() {
        open(other.channel, flowOf(listOf(same)), samples = listOf(line))
        compose.waitUntil(5_000) { asked.isNotEmpty() }
        assertEquals(listOf(line.channel), asked)
        assertNull(wanted.value.variant)
    }

    @Test
    fun theLinePlaysWhereNobodySaysTheyAreOne() {
        open(other.channel, flowOf(emptyList()))
        assertEquals(listOf(line.channel), asked)
        asked.clear()
        open(other.channel, emptyFlow())
        compose.waitUntil(10_000) { asked.isNotEmpty() }
        assertEquals("in doubt", listOf(line.channel), asked)
    }

    /** Leaving the live and coming back to it is no way round the minute. */
    @Test
    fun theMinuteHoldsFromOneLiveToTheNext() {
        open(on = null, flowOf(listOf(same)))
        repeat(2) {
            wanted.value = openLive(line.channel)
            compose.waitForIdle()
            asked.clear()
            engine.end()
            compose.waitUntil(5_000) { asked.isNotEmpty() }
            assertEquals(listOf(if (it == 0) other.channel else line.channel), asked)
            show(on = null)
        }
    }

    /** Listed with the qualities, by the names of the sources, and played by hand from there; nothing else is on the screen for them. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theOtherSourceIsAmongTheQualities() {
        open(on = null, flowOf(listOf(same)))
        // Found on another thread, which the screen does not wait for: until then a long OK opens the banner in full, which then names the source.
        wanted.value = wanted.value.copy(bannerVisible = true, bannerOpen = true)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Lumen", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
        compose.onNode(hasText("Lumen", substring = true)).assertExists()
        compose.onAllNodes(hasText("Orage", substring = true)).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertEquals(listOf(line.channel, other.channel), asked)
    }

    /** Its twin is no line of the list, which may have a hundred thousand of them: none of what is drawn or pressed goes through it. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theListIsNotGoneThroughOnTheScreenThread() {
        val passes = mutableListOf<String>()
        val hidden = ChannelVariant("v", listOf(line.channel, Channel("t", "hidden")))
        open(on = null, flowOf(listOf(hidden)), passes = passes)
        compose.waitForIdle()
        passes.clear()
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.DirectionCenter); pressKey(Key.DirectionCenter); pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        wanted.value = wanted.value.copy(bannerVisible = true, bannerOpen = false)
        compose.waitForIdle()
        engine.end()
        compose.waitUntil(5_000) { asked.size > 1 }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), passes)
    }

    @Test
    fun aSwitchSaysTheOtherSource() {
        open(on = null, flowOf(listOf(same)))
        engine.end()
        compose.waitUntil(5_000) { asked.size == 2 }
        compose.waitForIdle()
        compose.onNode(hasText("Basculé sur Orage", substring = true)).assertExists()
    }

    /** The guide of a quality is often missing: that of its line tells too. */
    @Test
    fun theCapReadsItsLineToo() {
        val programme = RatedProgramme(SAMPLE_TIME, age = 10, isOnAdultChannel = false)
        val untold = RatedProgramme(null, null, isOnAdultChannel = false)
        open(otherHd, flowOf(listOf(same)), rated = { if (it == other.channel) programme.copy(age = 16) else if (it == otherHd) untold else programme })
        assertTrue(asked.isEmpty())
        open(otherHd, flowOf(listOf(same)), rated = { if (it == other.channel) programme else if (it == otherHd) programme.copy(age = 16) else programme })
        assertTrue("whichever of them tells more", asked.isEmpty())
        open(otherHd, flowOf(listOf(same)), rated = { if (it == otherHd) untold else programme })
        compose.waitUntil(5_000) { asked.isNotEmpty() }
        assertEquals(listOf(otherHd), asked)
    }
}
