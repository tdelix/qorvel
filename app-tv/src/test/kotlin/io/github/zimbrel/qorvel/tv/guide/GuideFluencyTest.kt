@file:OptIn(InternalComposeTracingApi::class)

package io.github.zimbrel.qorvel.tv.guide

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.reminders.reminderOf
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.measureTime
import kotlinx.coroutines.flow.onEach

/** What a key costs in the grid of a long list, counted rather than timed: what is composed again, and the reads. Fictive channels only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class GuideFluencyTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    /** The functions of the guide that ran, by name: one that Compose skips is not there. */
    private val composed = mutableListOf<String>()
    private var summaries = 0
    private var time = SAMPLE_TIME

    private val tracer = object : CompositionTracer {
        override fun isTraceInProgress() = true
        override fun traceEventEnd() = Unit
        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
            if (info.startsWith(GUIDE_PACKAGE)) composed += info.removePrefix(GUIDE_PACKAGE).substringBefore(' ')
        }
    }

    private val reminders = FakeReminders()

    @After
    fun tearDown() = Composer.setTracer(null)

    private fun show() {
        Composer.setTracer(tracer)
        val countries = listOf("FR", "BE", "DE", "ES", "IT", "NL", "PT", "GB", "PL", "RO", null)
        val samples = List(SIZE) { ListedSample(it + 1, "Channel ${it + 1}", countries[it * 11 / SIZE], null, replayDays = 7.takeIf { _ -> it % 2 == 0 }) }
        val lists = listsOf(samples)
        val halfHours = { channel: Channel -> List(20) { listed(-131 + it * 30, -101 + it * 30, "Programme ${channel.key} $it") } }
        val source = guideSource(RenderLevel.LIGHT, object : Clock { override fun now() = time }, asked = { _, _ -> summaries++ }, reminders = reminders.source, programmesOf = halfHours)
        val shown = measureTime {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
                InterfaceLanguage("fr") {
                    QorvelTheme { GuideScreen(lists, ChannelRanking.COUNTRY, samples[SIZE / 2].channel, null, source, { _, _ -> }, { _, _, _ -> }, {}) }
                }
            }
            repeat(2) { settle() }
        }
        println("grid of $SIZE channels shown in $shown")
        assertTrue("the names of what is composed are seen", count("GuideLine") >= LINES)
        forget()
    }

    /** A list in [ranking] of [samples], opened on [on], its reads of the guide counted by line. */
    private fun showOf(samples: List<ListedSample>, ranking: ChannelRanking, on: Channel, wanted: MutableList<Int> = mutableListOf()) {
        Composer.setTracer(tracer)
        val halfHours = { channel: Channel -> List(20) { listed(-131 + it * 30, -101 + it * 30, "Programme ${channel.key} $it") } }
        val base = guideSource(RenderLevel.LIGHT, object : Clock { override fun now() = time }, asked = { _, _ -> summaries++ }, programmesOf = halfHours)
        val source = GuideSource(
            windows = { shown, language -> base.windows(shown.onEach { wanted += it.channels.size }, language) },
            base.programme, base.logoUrl, base.logos, base.clock, base.renderLevel,
        )
        val lists = listsOf(samples)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { GuideScreen(lists, ranking, on, null, source, { _, _ -> }, { _, _, _ -> }, {}) } }
        }
        repeat(2) { settle() }
        forget()
    }

    private fun count(name: String) = composed.count { it == name }

    private fun forget() {
        composed.clear()
        summaries = 0
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun aKeyToAnotherLineComposesTheOneItBringsIn() {
        show()
        repeat(30) { index ->
            forget()
            press(if (index < 20) Key.DirectionDown else Key.DirectionUp)
            assertTrue("$index: $composed", count("GuideLine") <= MAX_LINES_OF_A_KEY)
            assertTrue("$index: $composed", count("Programme") <= MAX_LINES_OF_A_KEY * PROGRAMMES_OF_A_LINE)
        }
    }

    @Test
    fun aKeyAlongALineOnlyDrawsTheProgrammesItLeavesAndReaches() {
        show()
        press(Key.DirectionRight)
        forget()
        press(Key.DirectionRight)
        assertTrue("$composed", "Summary" in composed)
        assertEquals(emptyList<String>(), composed.filter { it in GRID })
    }

    /** Half an hour goes out on one side, another comes in on the other: the rest is placed again. */
    @Test
    fun aWindowThatMovesComposesWhatComesInAlone() {
        show()
        repeat(4) { press(Key.DirectionRight) }
        forget()
        press(Key.DirectionRight)
        assertEquals(0, count("GuideLine"))
        assertTrue("$composed", count("Programme") in 1..LINES)
    }

    /** The band is made again by what the groups do, and the grid by nothing of it: a key of the grid leaves the band as it is, the one that opens the groups the grid. */
    @Test
    fun theBandAndTheGridAreComposedApartFromEachOther() {
        show()
        repeat(6) {
            forget()
            press(Key.DirectionDown)
            assertEquals("down: $composed", 0, count("GuideBand"))
        }
        var opened = false
        repeat(20) {
            if (opened) return@repeat
            forget()
            press(Key.DirectionLeft)
            opened = composed.any { it.startsWith("GuideBand") }
            // Along the line the window may move; the press that opens the groups leaves the grid as it is.
            if (opened) {
                assertEquals("open: $composed", 0, count("GuideLine"))
                assertEquals("open: $composed", emptyList<String>(), composed.filter { it in GRID })
            }
        }
        assertTrue("the groups opened", opened)
    }

    @Test
    fun theTimeThatPassesComposesNoLine() {
        show()
        repeat(5) {
            time += 1.minutes
            compose.mainClock.advanceTimeBy(6_000)
            compose.waitForIdle()
        }
        assertEquals(emptyList<String>(), composed.filter { it in GRID || it == "Summary" })
    }

    @Test
    fun aKeyHeldDownReadsNoSummaryOnItsWay() {
        show()
        compose.mainClock.autoAdvance = false
        val took = measureTime {
            repeat(HELD) {
                compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionDown, pressDurationMillis = 0) }
                compose.mainClock.advanceTimeBy(50)
            }
        }
        println("$HELD keys in $took, ${took / HELD} each")
        assertEquals(0, summaries)
        compose.mainClock.autoAdvance = true
        settle()
        assertEquals(1, summaries)
    }

    @Test
    fun aJumpOverThousandsOfChannelsComposesTheLinesItShowsAlone() {
        show()
        press(Key.ChannelUp)
        forget()
        val took = measureTime { press(Key.ChannelUp) }
        println("group to group: $took")
        assertTrue("${count("GuideLine")}", count("GuideLine") <= LINES + 1)
    }

    /** A group may hold thousands of channels: what its grid reads is what it shows, and a few lines around. */
    @Test
    fun theGridOfAGroupOfFiveThousandChannelsReadsItsVisibleLinesAlone() {
        val wanted = mutableListOf<Int>()
        val samples = List(5_000) { ListedSample(it + 1, "Channel ${it + 1}", "FR", null) } + ListedSample(5_001, "Elsewhere", "BE", null)
        showOf(samples, ChannelRanking.COUNTRY, samples[2_500].channel, wanted)
        repeat(20) { press(Key.DirectionDown) }
        settle()
        assertTrue("$wanted", wanted.isNotEmpty() && wanted.all { it <= LINES + 2 * 3 })
    }

    /**
     * The column kept on its way from country to country, on 10,000 channels in 60 countries of 11 themes: each key composes the grid of
     * the group it reaches, and reads nothing it would leave at once.
     */
    @Test
    fun theColumnFromCountryToCountryComposesTheGridItShowsAlone() {
        val countries = List(60) { "C${it + 10}" }
        val themes = listOf("news", "sport", "kids", "movies", "documentary", "music", "series", "fun", "life", "food", "travel")
        val samples = List(10_000) { ListedSample(it + 1, "Channel ${it + 1}", countries[it * 60 / 10_000], themes[it % themes.size]) }
        showOf(samples, ChannelRanking.COUNTRY_THEME, samples[0].channel)
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        compose.mainClock.autoAdvance = false
        val took = measureTime {
            repeat(30) { index ->
                forget()
                compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionDown, pressDurationMillis = 0) }
                compose.mainClock.advanceTimeBy(50)
                assertTrue("$index: $composed", count("GuideLine") <= LINES + 1)
            }
        }
        println("country to country in the column: ${took / 30} a key")
        assertEquals("no summary on its way", 0, summaries)
        compose.mainClock.autoAdvance = true
        settle()
        assertEquals(1, summaries)
    }

    @Test
    fun aReminderComposesItsProgrammeAlone() {
        show()
        reminders.all.value = listOf(reminderOf(Channel("s", "${SIZE / 2 + 1}"), listed(19, 49, "Programme")))
        settle()
        assertEquals(listOf("Programme"), composed.filter { it in GRID })
    }

    private companion object {
        const val GUIDE_PACKAGE = "io.github.zimbrel.qorvel.tv.guide."
        val GRID = setOf("GuideLine", "ChannelCell", "Programmes", "Programme", "Header", "NowLine")
        const val SIZE = 12_000
        const val LINES = 7
        const val PROGRAMMES_OF_A_LINE = 7
        const val HELD = 60

        /** The one it brings on the screen, and another the list may compose ahead. */
        const val MAX_LINES_OF_A_KEY = 2
    }
}
