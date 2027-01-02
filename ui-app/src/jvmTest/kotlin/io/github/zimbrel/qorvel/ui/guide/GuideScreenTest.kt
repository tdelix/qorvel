package io.github.zimbrel.qorvel.ui.guide

import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.ui.comes
import kotlin.time.Duration.Companion.minutes
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.UiFormats
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.reminders.SampleReminders
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.jetbrains.skia.Bitmap
import org.junit.Rule
import org.junit.rules.TestRule

/** The guide under a finger, over several hundred channels: fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class GuideScreenTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private var sample = SampleGuide(channelsInFirstGroup = 400)
    private val windows = CopyOnWriteArrayList<GuideWindow>()
    private val reminders = SampleReminders()
    private val source by lazy { sample.source(onWindow = { windows += it }, reminders = reminders.source, time = time) }
    private val time by lazy { MutableStateFlow(sample.now) }
    private var direction by mutableStateOf(LayoutDirection.Ltr)
    private var accent = Color.Unspecified
    private var fontScale = 1f
    private var held by mutableStateOf(HeldGuide().also { it.show(Country("FR").encode()) })
    private var gapsShown = 0
    private val watched = mutableListOf<Pair<Channel, Int>>()
    private val replayed = mutableListOf<Pair<Channel, LiveReplay>>()
    private var sizeClass by mutableStateOf(WindowSizeClass.of(360f, 740f))
    private var playing by mutableStateOf<GuidePlaying?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val loop = SceneLoop()
    private var nanos = 0L
    private var isWarm = false

    private val scene by lazy {
        ImageComposeScene(360, 740, density = Density(1f, fontScale), coroutineContext = loop) {
            UiAppTheme {
                accent = LocalUiAppColors.current.accent
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    GuideScreen(
                        source, held, ListGrouping.COUNTRY, playing, { channel, group -> watched += channel to group.channels.size }, { channel, replay, _ -> replayed += channel to replay },
                        gaps = { gapsShown++ }, sizeClass = sizeClass,
                    )
                }
            }
        }
    }

    @AfterTest
    fun stop() {
        scene.close()
        scope.cancel()
    }

    private fun frames(count: Int) = repeat(count) { Thread.sleep(20); frame() }

    private fun frame() {
        loop.run()
        nanos += 16_000_000
        scene.render(nanos).close()
        loop.run()
    }

    /** The first grid of the class takes its time: its texts and its font are read, and its code is new. */
    private fun settle() {
        comes({ frames(1) }) { windows.isNotEmpty() }
        frames(if (isWarm) 15 else 60)
        isWarm = true
    }

    private fun event(type: PointerEventType, x: Float, y: Float) {
        scene.sendPointerEvent(type, Offset(x, y), timeMillis = nanos / 1_000_000, type = PointerType.Touch)
        frame()
    }

    private fun tap(x: Float, y: Float) {
        event(PointerEventType.Press, x, y)
        event(PointerEventType.Release, x, y)
        settle()
    }

    private fun drag(fromX: Float, fromY: Float, dx: Float, dy: Float) {
        event(PointerEventType.Press, fromX, fromY)
        repeat(20) { event(PointerEventType.Move, fromX + dx * (it + 1) / 20, fromY + dy * (it + 1) / 20) }
        // Held still before it is let go: the grid does not run on.
        repeat(10) { event(PointerEventType.Move, fromX + dx, fromY + dy) }
        event(PointerEventType.Release, fromX + dx, fromY + dy)
        settle()
    }

    @Test
    fun aTouchOnAChannelPlaysItAmongItsGroup() {
        settle()
        tap(30f, 28f + 58f + 20f)
        assertEquals(listOf(sample.channel(1) to 400), watched.toList())
    }

    @Test
    fun aTouchOnAProgrammeOpensItsSheet() {
        settle()
        tap(150f, 28f + 20f)
        assertEquals(GuidePanel.PROGRAMME, held.panel)
        assertEquals(sample.channel(0), held.chosen?.channel)
        assertTrue(watched.isEmpty(), "nothing plays before it is asked for")
    }

    @Test
    fun aProgrammeToComeIsRemindedOfThenForgottenFromItsSheet() {
        settle()
        val toCome = Airing(sample.channel(0), ListedProgramme(sample.now + 1.hours, sample.now + 2.hours, "Marées hautes"))
        held.touched(toCome, isDescribedBeside = false)
        frames(60)
        tap(60f, 706f)
        assertEquals(listOf(sample.channel(0) to toCome.programme.start), reminders.all.value.map { it.channel to it.start })
        tap(60f, 706f)
        assertEquals(emptyList(), reminders.all.value)
        assertEquals(GuidePanel.PROGRAMME, held.panel)
        assertTrue(watched.isEmpty())
    }

    /** The row of the commands touched all along: what each place opens. */
    @Test
    fun theCommandsLeadToTheGroupsTheDaysNowAndTheEvening() {
        val reached = mutableSetOf<String>()
        for (x in 20..340 step 20) {
            held.goTo(sample.now + 30.hours)
            settle()
            tap(x.toFloat(), 740f - 24f)
            when {
                held.panel != GuidePanel.NONE -> reached += held.panel.name
                held.from == null -> reached += "now"
                held.from != sample.now + 30.hours -> { reached += "evening"; assertEquals(evening(sample.now) - 5.minutes, held.from) }
            }
            held.panel = GuidePanel.NONE
        }
        assertEquals(setOf("GROUPS", "DAYS", "now", "evening"), reached)
    }

    /** The days of the panel, from the first one. */
    private fun days() = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
        .filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }.sortedBy { it.positionInRoot.y }

    /** The one that starts at [at], which is not today. */
    private fun day(at: Instant) = days().single { day -> day.config[SemanticsProperties.Text].any { it.text == UiFormats().day(at) } }

    private fun assertTodayShows() =
        assertEquals(listOf(UiFormats().shortDay(sample.now)), days().filter { it.config[SemanticsProperties.Selected] }.map { it.config[SemanticsProperties.Text].last().text }, "today is the one that shows")

    /** Whether the first one in sight is seen in part alone; the chosen one is whole. */
    private fun cutAtTheTop(): Boolean {
        held.panel = GuidePanel.DAYS
        settle()
        val seen = days().filter { it.boundsInRoot.height > 0f }
        val chosen = seen.single { it.config[SemanticsProperties.Selected] }
        assertEquals(chosen.size.height.toFloat(), chosen.boundsInRoot.height, "the chosen one is whole")
        return seen.first().let { it.boundsInRoot.height < it.size.height }
    }

    @Test
    fun anOlderDayIsCutAboveTheOnesInSight() = assertTrue(cutAtTheTop())

    @Test
    fun anOlderDayIsCutInTextsTwiceAsLarge() {
        fontScale = 2f
        assertTrue(cutAtTheTop())
    }

    @Test
    fun noDayIsCutWhereThereIsNoneAbove() {
        sample = SampleGuide(channelsInFirstGroup = 400, hasReplay = false)
        assertFalse(cutAtTheTop())
    }

    /** What is on shows from a little before it: from the day before, then. */
    @Test
    fun justAfterMidnightADayIsShownFromItsStart() {
        val today = dayStart(sample.now)
        sample = SampleGuide(channelsInFirstGroup = 400, now = today + 5.minutes)
        settle()
        held.panel = GuidePanel.DAYS
        settle()
        assertTodayShows()
        for (start in listOf(2, -1).map { dayStart(today, it) }) {
            held.goTo(null)
            held.panel = GuidePanel.DAYS
            settle()
            day(start).boundsInRoot.center.let { tap(it.x, it.y) }
            assertEquals(start, held.from)
        }
    }

    /** Moved by a finger, but still at what is on: today still shows, and another day is shown from its start. */
    @Test
    fun justAfterMidnightAGridMovedALittleIsStillOnToday() {
        val today = dayStart(sample.now)
        sample = SampleGuide(channelsInFirstGroup = 400, now = today + 5.minutes)
        settle()
        for ((away, start) in listOf(2 to today - 5.minutes, -1 to today - 5.minutes, 2 to today - 30.minutes)) {
            held.goTo(start)
            held.panel = GuidePanel.DAYS
            settle()
            assertTodayShows()
            day(dayStart(today, away)).boundsInRoot.center.let { tap(it.x, it.y) }
            assertEquals(dayStart(today, away), held.from)
        }
    }

    /** All that the channels of the list keep, be it of one of them. */
    @Test
    fun theWholeReplayIsInTheGuideAndNoMoreWithoutAny() {
        val then = dayStart(sample.now, -6) + 10.hours
        held.goTo(then)
        settle()
        assertEquals(then, held.from)
        assertTrue(windows.last().let { it.from <= then && it.until > then }, "${windows.last()}")
    }

    @Test
    fun withoutReplayADayFurtherBackThanThreeIsLeft() {
        sample = SampleGuide(channelsInFirstGroup = 400, hasReplay = false)
        held.goTo(dayStart(sample.now, -6) + 10.hours)
        settle()
        assertEquals(dayStart(sample.now, -3), held.from)
    }

    /** A provider may send less of the past than its replay keeps. */
    @Test
    fun aPastWithoutAnyProgrammeIsSaid() {
        val nothing = runBlocking { getString(Res.string.list_no_guide) }
        fun saying() = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
            .filter { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == nothing } }.partition { it.config.getOrNull(SemanticsProperties.Role) == null }
        // Not one of the lines without a guide, which are buttons.
        fun said() = saying().first.size
        held.goTo(dayStart(sample.now, -6) + 10.hours)
        settle()
        assertEquals(1, said())
        val (it, withoutGuide) = saying()
        assertTrue(withoutGuide.isNotEmpty(), "both are on screen")
        assertTrue(withoutGuide.none { line -> line.boundsInRoot.overlaps(it.single().boundsInRoot) }, "over no other text")
        held.goTo(dayStart(sample.now, -1) + 10.hours)
        settle()
        assertEquals(0, said())
        held.goTo(null)
        settle()
        assertEquals(0, said())
    }

    @Test
    fun aLineWithoutAGuideLeadsToTheChoiceOfOne() {
        settle()
        // The fifth channel has none.
        tap(320f, 28f + 4 * 58f + 20f)
        assertEquals(GuidePanel.GAPS, held.panel)
        assertTrue(gapsShown > 0)
    }

    @Test
    fun theGroupStaysWhenAChannelOfItThatIsAFavouriteTooIsWatched() {
        val engine = FakePlaybackEngine<Any>()
        val session = LiveSession(scope, engine, MutableStateFlow(List(9) { sample.channel(it) }), sample.channel(5)) { PlaybackItem("http://stream.invalid/live") }
        session.start()
        held = HeldGuide()
        playing = GuidePlaying(session, { m -> Box(m) }, {})
        settle()
        assertEquals(Country("FR").encode(), held.group, "the first one that has it")
        session.tune(sample.channel(0))
        settle()
        assertEquals(Country("FR").encode(), held.group)
        session.close()
    }

    /** Nothing plays, or a channel watched last: the guide opens on a group of the list, and on them when they are asked for. */
    @Test
    fun theChannelsWatchedLastAreShownWhenTheyAreAskedForAlone() {
        sample = SampleGuide(channelsInFirstGroup = 400, recent = listOf(300, 5))
        held = HeldGuide().apply { openOn(listOf(sample.channel(300))) }
        settle()
        assertEquals(Country("FR").encode(), held.group)
        held.show(OrderContainer.Recent.encode())
        settle()
        assertEquals(OrderContainer.Recent.encode(), held.group)
        assertEquals(listOf(sample.channel(300), sample.channel(5)), windows.last().channels)
    }

    @Test
    fun withNothingPlayingItOpensOnTheLineItIsToldAndTheGroupThatHasIt() {
        held = HeldGuide().apply { openOn(listOf(Channel("gone", "1"), sample.channel(200))) }
        settle()
        assertEquals(Country("FR").encode(), held.group)
        assertEquals(200, held.lines.firstVisibleItemIndex, "the first that is there")
        assertTrue(watched.isEmpty(), "nothing plays")
    }

    private fun <T> drawn(read: (Bitmap) -> T): T = scene.render(nanos).use { image -> Bitmap.makeFromImage(image).use(read) }

    /** The middle of the line of the time in [columns], right above the first programmes; null where there is none. */
    private fun lineOfTheTime(columns: IntRange = 92 until 360): Int? = drawn { pixels ->
        val found = columns.filter { pixels.getColor(it, 28) == accent.toArgb() }
        if (found.isNotEmpty()) assertEquals(listOf(found.first(), found.first() + 1), found, "one line, two pixels wide")
        found.lastOrNull()
    }

    /** What is not of the line of the time at [x], among [rows]. */
    private fun notCrossed(x: Int, rows: IntRange) = drawn { pixels -> rows.filter { y -> (x - 1..x).any { pixels.getColor(it, y) != accent.toArgb() } } }

    /** The same but where the lines have their titles, which are over it. */
    private fun cut(x: Int, rows: IntRange): List<Int> {
        val scrolled = held.lines.firstVisibleItemScrollOffset
        return notCrossed(x, rows).filter { y -> abs((y - 28 + scrolled) % 58 + 0.5f - 29) > 20 }
    }

    /** The fifth channel has no guide. The grid starts 17 minutes before now, at 3.3 pixels a minute. */
    @Test
    fun theTimeCrossesEveryLineWhateverItHas() {
        settle()
        assertEquals(92 + 56, lineOfTheTime())
        assertEquals(emptyList(), cut(148, 28 until 28 + 10 * 58))
        drag(300f, 500f, 0f, -300f)
        assertTrue(held.lines.firstVisibleItemIndex > 0)
        assertEquals(emptyList(), cut(148, 28 until 28 + 10 * 58), "it stays there as the lines move")
    }

    /** From the end of a programme to the start of the next one, over what is between them: a pixel after the other, for three quarters of an hour. */
    @Test
    fun theLineOfTheTimeIsWholeFromAProgrammeToTheNextOne() {
        settle()
        repeat(150) {
            assertEquals(emptyList(), cut(assertNotNull(lineOfTheTime()), 28 until 28 + 10 * 58), "${time.value}")
            time.value += 18.seconds
            frames(1)
        }
        frames(5)
        assertTrue(assertNotNull(lineOfTheTime()) > 148 + 140)
    }

    /** Whatever letter the line is on, as it moves: those of the titles and those of the channel without a guide, the fifth one. */
    private fun assertTheTextsAreOverTheLineOfTheTime(columns: IntRange) {
        val over = mutableMapOf<Int, Int>()
        repeat(12) {
            val x = assertNotNull(lineOfTheTime(columns))
            drawn { pixels ->
                repeat(10) { line ->
                    val middle = 28 + line * 58 + 29
                    val hasLetters = (middle - 18..middle + 18).any { y -> (x - 1..x).any { Color(pixels.getColor(it, y)).blue > 0.45f } }
                    if (hasLetters) over[line] = (over[line] ?: 0) + 1
                }
            }
            time.value += 1.minutes
            frames(5)
        }
        assertTrue((over[4] ?: 0) >= 3, "the line without a guide: $over")
        assertTrue(over.count { (line, times) -> line != 4 && times >= 3 } >= 3, "the programmes: $over")
    }

    @Test
    fun theTextsAreOverTheLineOfTheTime() {
        settle()
        assertTheTextsAreOverTheLineOfTheTime(92 until 360)
    }

    @Test
    fun rightToLeftTheTextsAreOverTheLineOfTheTimeToo() {
        direction = LayoutDirection.Rtl
        settle()
        assertTheTextsAreOverTheLineOfTheTime(0 until 268)
    }

    @Test
    fun theLineOfTheTimeStopsAtTheLastChannel() {
        held.show(Country("BE").encode())
        settle()
        val x = assertNotNull(lineOfTheTime())
        val end = 28 + 3 * 58
        assertEquals(emptyList(), cut(x, 28 until end))
        assertEquals((end until 600).toList(), notCrossed(x, end until 600), "nothing under the last one")
    }

    @Test
    fun rightToLeftTheLineOfTheTimeIsOnTheOtherSide() {
        direction = LayoutDirection.Rtl
        settle()
        assertEquals(360 - 92 - 56, lineOfTheTime(0 until 268))
        assertEquals(emptyList(), cut(212, 28 until 28 + 10 * 58))
    }

    /** It goes with the hours, under the channels, and is on no other day. */
    @Test
    fun theLineOfTheTimeGoesWithTheHoursAndLeavesWithThem() {
        settle()
        held.goTo(sample.now - 50.minutes)
        settle()
        assertEquals(92 + 165, lineOfTheTime())
        for (start in listOf(sample.now + 5.minutes, sample.now - 90.minutes, sample.now + 26.hours, sample.now - 26.hours)) {
            held.goTo(start)
            settle()
            assertEquals(null, lineOfTheTime(), "$start")
            assertEquals((28 until 600).toList(), notCrossed(91, 28 until 600), "not over the channels")
            val whole = drawn { pixels -> (92 until 360).filter { x -> (31 until 36).all { pixels.getColor(x, it) == accent.toArgb() } } }
            assertEquals(emptyList(), whole, "in a programme, $start")
        }
        held.goTo(null)
        settle()
        assertEquals(92 + 56, lineOfTheTime())
    }

    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun theTimeThatPassesMovesItsLineAndComposesNoOther() {
        val composed = CopyOnWriteArrayList<String>()
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventEnd() = Unit
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { composed += info.substringBefore(' ').substringAfterLast('.') }
        })
        try {
            settle()
            val grid = setOf("GuideGrid", "NowLine", "Hours", "Line", "ChannelCell", "Programmes")
            assertEquals(grid, composed.filter { it in grid }.toSet(), "the names of what is composed are seen")
            composed.clear()
            repeat(5) {
                time.value += 2.minutes
                frames(5)
            }
            assertEquals(92 + 89, lineOfTheTime())
            assertEquals(emptyList(), composed.filter { it in grid })
        } finally {
            Composer.setTracer(null)
        }
    }

    @Test
    fun aTouchGoesThroughTheLineOfTheTime() {
        settle()
        val x = assertNotNull(lineOfTheTime()).toFloat()
        tap(x, 28f + 20f)
        assertEquals(GuidePanel.PROGRAMME, held.panel)
        assertEquals(sample.channel(0), held.chosen?.channel)
        held.panel = GuidePanel.NONE
        settle()
        tap(x, 28f + 4 * 58f + 20f)
        assertEquals(GuidePanel.GAPS, held.panel)
    }

    @Test
    fun aFingerGoesAlongTheHoursAndBackToNow() {
        settle()
        drag(300f, 200f, -165f, 0f)
        val moved = assertNotNull(held.from) - startFor(sample.now)
        assertTrue(moved in 0.6.hours..1.hours, "about fifty minutes: $moved")
        held.goTo(null)
        settle()
        assertTrue(windows.last().from <= sample.now && windows.last().until > sample.now)
    }

    @Test
    fun aLongListIsReadAFewLinesAtATime() {
        settle()
        repeat(6) { drag(200f, 600f, 0f, -500f) }
        assertTrue(held.lines.firstVisibleItemIndex > 20, "it went down: ${held.lines.firstVisibleItemIndex}")
        assertTrue(windows.isNotEmpty())
        assertTrue(windows.all { it.channels.size <= 25 && it.until - it.from <= 6.hours }, "never the whole guide: ${windows.maxOf { it.channels.size }}")
    }

    @Test
    fun whatPlaysKeepsItsPictureAndItsStreamAcrossTheSizesOfTheWindow() {
        var made = 0
        val engine = FakePlaybackEngine<Any>()
        val session = LiveSession(scope, engine, MutableStateFlow(listOf(sample.channel(3))), sample.channel(3)) { PlaybackItem("http://stream.invalid/live") }
        session.start()
        playing = GuidePlaying(session, { m -> DisposableEffect(Unit) { made++; onDispose { } }; Box(m) }, {})
        settle()
        assertEquals(1, made)
        sizeClass = WindowSizeClass.of(600f, 900f)
        settle()
        sizeClass = WindowSizeClass.of(1000f, 700f)
        settle()
        assertEquals(1, made, "the picture was moved, not made again")
        assertEquals(1, engine.preparations, "the stream was opened once")
        session.close()
    }

    @Test
    fun aTurnKeepsTheHoursAndTheLines() {
        settle()
        drag(200f, 600f, 0f, -300f)
        held.goTo(sample.now + 26.hours)
        settle()
        val line = held.lines.firstVisibleItemIndex
        sizeClass = WindowSizeClass.of(740f, 360f)
        settle()
        assertEquals(sample.now + 26.hours, held.from)
        assertEquals(line, held.lines.firstVisibleItemIndex)
    }
}
