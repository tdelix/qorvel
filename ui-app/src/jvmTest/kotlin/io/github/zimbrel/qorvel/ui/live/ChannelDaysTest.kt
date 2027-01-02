package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.DayProgrammes
import io.github.zimbrel.qorvel.core.db.GuideDay
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.data_error_title
import io.github.zimbrel.qorvel.resources.guide_remind
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.list_no_programme_that_day
import io.github.zimbrel.qorvel.resources.list_no_replay
import io.github.zimbrel.qorvel.resources.list_on_air
import io.github.zimbrel.qorvel.resources.list_watch_again
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.UiFormats
import io.github.zimbrel.qorvel.ui.guide.dayStart
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.arrows
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.junit.Rule
import org.junit.rules.TestRule

/** The days of a channel, from its programmes: those of its replay, today and those to come. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class ChannelDaysTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val noon = dayStart(Instant.parse("2026-12-14T12:00:00Z")) + 12.hours
    private var now = noon
    private val clock = object : Clock { override fun now() = this@ChannelDaysTest.now }
    private fun day(away: Int) = dayStart(noon, away)

    private fun channel(key: String) = Channel("s", key)
    private val rows = listOf(
        LiveChannel(channel("1"), "One", 1, hasReplay = true, replayDays = 3), LiveChannel(channel("2"), "Two", 2),
        LiveChannel(channel("3"), "Three", 3, hasReplay = true), LiveChannel(channel("4"), "Four", 4, hasReplay = true, replayDays = 1),
    )

    /** Two a day, but for the second day before this one: nothing of it came. */
    private val all = (-7..6).filter { it != -2 }.flatMap { away ->
        listOf(ListedProgramme(day(away) + 6.hours, day(away) + 7.hours, "Morning $away"), ListedProgramme(day(away) + 20.hours, day(away) + 21.hours, "Evening $away"))
    } + ListedProgramme(noon - 1.hours, noon + 1.hours, "On air")

    private var programmes: (Channel, Flow<GuideDay>) -> Flow<DayProgrammes> = programmesAmong(all)
    private val held = HeldChannelList(ChannelListState(open = "g", programmesOf = channel("1")))
    private val replayed = mutableListOf<Pair<Channel, LiveReplay>>()
    private val watched = mutableListOf<Channel>()
    private var isShown by mutableStateOf(true)
    private var hasKeys = false
    private var width = 400
    private val loop = SceneLoop()
    private val scene by lazy {
        ImageComposeScene(width, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalKeyAim provides KeyAim().also { it.isOn = hasKeys }) {
                    if (isShown) ChannelListScreen(
                        ChannelListSource({ flowOf(listOf(LiveGroup("g", "Group", rows))) }, { flowOf(null) }, { channel, days -> programmes(channel, days) }, clock), null,
                        { watched += it }, { channel, replay -> replayed += channel to replay }, null, Modifier.fillMaxSize().arrows(LocalFocusManager.current), held,
                    )
                }
            }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun name(away: Int) = UiFormats().day(day(away))

    private fun tabs() = hands.nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }.sortedBy { it.boundsInRoot.left }

    private fun chosen() = with(hands) { tabs().filter { it.config[SemanticsProperties.Selected] }.map { it.says() } }

    private fun show(away: Int) {
        held.programmes.day = day(away)
        // The line goes along to it.
        hands.frames(60)
    }

    @Test
    fun aTouchOnYesterdayShowsItsProgrammesWhichAreReplayed() = hands.run {
        until("On air")
        assertEquals(listOf(name(0)), chosen())
        touch(name(-1))
        assertEquals(listOf(name(-1)), chosen())
        assertTrue(shows("Morning -1") && shows("Evening -1") && !shows("On air") && !shows("Morning 0"))
        val line = nodes().single { "Evening -1" in it.says() }
        assertTrue(said(Res.string.list_watch_again) in line.says())
        checkNotNull(line.config[SemanticsActions.OnClick].action)()
        val (of, replay) = replayed.single()
        assertEquals(Triple(channel("1"), ReplaySlot(day(-1) + 20.hours, day(-1) + 21.hours), "Evening -1"), Triple(of, replay.slot, replay.title))
        assertEquals(emptyList(), watched.toList())
    }

    @Test
    fun todayOpensOnWhatIsOnAndAnotherDayAtItsStart() = hands.run {
        programmes = programmesAmong(List(48) { ListedProgramme(day(-1) + it.hours, day(-1) + (it + 1).hours, "Number $it") })
        until("Number 36")
        assertEquals(11, held.programmes.scroll.firstVisibleItemIndex, "the one before what is on")
        touch(name(-1))
        assertEquals(0, held.programmes.scroll.firstVisibleItemIndex)
        assertTrue(shows("Number 0"))
    }

    /** What is said of the rest of the day, if anything is, comes after it. */
    @Test
    fun aGuideThatStoppedBeforeNowOpensOnItsLastProgramme() = hands.run {
        programmes = programmesAmong(List(22) { ListedProgramme(day(0) + 30.minutes * it, day(0) + 30.minutes * (it + 1), "Half $it") })
        until("Half 21")
        assertFalse(shows("Half 0,"), "its start is out of sight")
    }

    @Test
    fun theReplayTellsHowFarBackTheDaysGo() = hands.run {
        for ((key, first) in listOf("1" to -3, "2" to 0, "3" to -7, "4" to -1)) {
            held.state = held.state.programmesFor(null)
            held.state = held.state.programmesFor(channel(key))
            held.programmes.day = day(first)
            frames()
            assertEquals(listOf(name(first)), chosen(), "channel $key")
            assertEquals(name(first), tabs().first().says(), "channel $key has none before")
            show(first - 1)
            assertEquals(listOf(name(0)), chosen(), "channel $key: a day out of its replay leaves its place to today")
        }
    }

    @Test
    fun aDayToComeIsRemindedOfWithoutReplayToo() = hands.run {
        held.state = held.state.programmesFor(channel("2"))
        until("On air")
        assertTrue(shows(Res.string.list_no_replay), "what is over today")
        touch(name(1))
        assertTrue(shows("Morning 1"))
        assertTrue(shows(Res.string.guide_remind))
        assertFalse(shows(Res.string.list_no_replay))
    }

    @Test
    fun aDayWhoseProgrammesNeverCameIsSaidInOneLine() = hands.run {
        show(-2)
        until(Res.string.list_no_programme_that_day)
        assertFalse(shows("Morning") || shows(Res.string.list_no_guide))
        programmes = noProgrammes
        held.state = held.state.programmesFor(channel("2"))
        until(Res.string.list_no_guide)
        assertFalse(shows(Res.string.list_no_programme_that_day), "nothing at all today: no guide covers it")
    }

    /** Beside the list, one channel follows another without the programmes ever leaving the screen. */
    @Test
    fun anotherChannelBesideTheListIsPlacedByItsOwnProgrammes() = hands.run {
        width = 1024
        val hours = programmesAmong(List(24) { ListedProgramme(day(0) + it.hours, day(0) + (it + 1).hours, "Number $it") })
        val halves = programmesAmong(List(48) { ListedProgramme(day(0) + 30.minutes * it, day(0) + 30.minutes * (it + 1), "Half $it") })
        programmes = { channel, days -> (if (channel == channel("3")) halves else hours)(channel, days) }
        until("Number 12")
        assertEquals(11, held.programmes.scroll.firstVisibleItemIndex)
        held.state = held.state.programmesFor(channel("3"))
        until("Half 24")
        assertEquals(23, held.programmes.scroll.firstVisibleItemIndex, "the one before what is on")
        assertFalse(shows("Number"))
    }

    /** The first day of a replay has its end alone: what is before in it says so. */
    @Test
    fun whatHasGoneOutOfTheReplayIsNotReplayed() = hands.run {
        held.state = held.state.programmesFor(channel("4"))
        show(-1)
        until("Morning -1")
        assertTrue(said(Res.string.list_no_replay) in nodes().single { "Morning -1" in it.says() }.says())
        assertTrue(said(Res.string.list_watch_again) in nodes().single { "Evening -1" in it.says() }.says())
    }

    @Test
    fun aDayThatCouldNotBeReadIsNotSaidToBeEmpty() = hands.run {
        programmes = { _, days -> days.map { DayProgrammes(it, emptyList(), isUnread = true) } }
        show(-1)
        until(Res.string.data_error_title)
        assertFalse(shows(Res.string.list_no_programme_that_day) || shows(Res.string.list_no_guide))
    }

    /** However long a day takes to be read, what shows is never of another. */
    @Test
    fun theProgrammesOfADayNeverShowUnderAnother() = hands.run {
        val isRead = MutableStateFlow<Instant?>(day(0))
        programmes = { _, days -> combine(days, isRead.filterNotNull()) { _, read -> DayProgrammes(GuideDay(read, dayStart(read, 1)), all.filter { it.start >= read && it.start < dayStart(read, 1) }) } }
        until("On air")
        touch(name(-1))
        assertFalse(shows("On air") || shows("Morning") || shows(Res.string.list_no_programme_that_day))
        isRead.value = day(-1)
        until("Morning -1")
    }

    /** The whole screen takes the list away. */
    @Test
    fun theDayAndThePlaceInItAreFoundAgain() = hands.run {
        programmes = programmesAmong(List(48) { ListedProgramme(day(-1) + it.hours, day(-1) + (it + 1).hours, "Number $it") })
        show(-1)
        until("Number 0")
        held.programmes.scroll.dispatchRawDelta(300f)
        frames()
        val place = held.programmes.scroll.firstVisibleItemIndex
        assertTrue(place > 0)
        isShown = false
        frames()
        isShown = true
        until("Number $place")
        assertEquals(listOf(name(-1)), chosen())
        assertEquals(place, held.programmes.scroll.firstVisibleItemIndex)
        held.state = held.state.programmesFor(channel("3"))
        frames()
        assertEquals(listOf(name(0)), chosen(), "those of another channel are shown from today")
        assertNull(held.programmes.day)
    }

    @Test
    fun midnightMakesTodayOfTomorrow() = hands.run {
        show(1)
        until("Morning 1")
        isShown = false
        frames()
        now = day(1)
        isShown = true
        until("Morning 1")
        assertEquals(listOf(name(1)), chosen())
        assertTrue(shows("Morning 1") && !shows("Evening 0"))
        held.programmes.day = null
        frames()
        assertEquals(listOf(name(1)), chosen(), "today")
    }

    @Test
    fun theKeysGoFromTodayToTheDayBeforeThenToItsProgrammes() = hands.run {
        hasKeys = true
        fun focused() = nodes().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.map { it.says() }
        until("On air")
        assertEquals(listOf(name(0)), focused())
        press(Key.DirectionLeft)
        assertEquals(listOf(name(-1)), focused())
        assertTrue(shows("On air"), "going through the days chooses none")
        press(Key.Enter)
        frames()
        assertEquals(listOf(name(-1)), chosen())
        assertEquals(listOf(name(-1)), focused())
        press(Key.DirectionDown)
        press(Key.Enter)
        assertEquals(listOf<String?>("Morning -1"), replayed.map { it.second.title })
    }

    @Test
    fun whatIsOnIsWatchedAndSeenAgainFromItsBeginningAsBefore() = hands.run {
        until(Res.string.list_on_air)
        checkNotNull(nodes().single { it.says() == said(Res.string.list_watch_again) }.config[SemanticsActions.OnClick].action)()
        assertEquals(listOf(ReplaySlot(noon - 1.hours, noon + 1.hours)), replayed.map { it.second.slot })
        assertEquals(emptyList(), watched.toList())
    }
}
