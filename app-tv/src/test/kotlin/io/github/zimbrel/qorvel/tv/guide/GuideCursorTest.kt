package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.runtime.mutableStateOf
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Where the remote is in the grid of a group, which is read a few lines at a time and may change. */
class GuideCursorTest {

    private val time = mutableStateOf(SAMPLE_TIME)
    private val channel = GuideSamples::channel

    /** The lines of the group of the list in [ranking] that has [on], the favourites aside. */
    private fun linesOf(
        samples: List<ListedSample> = GuideSamples.channels,
        favourites: List<Int> = listOf(12, 4),
        ranking: ChannelRanking = ChannelRanking.COUNTRY,
        on: Int = 11,
    ): GuideLines {
        val lists: ChannelLists = listsOf(samples, favourites)
        val ranked = lists.of(ranking)
        val group = ranked.groups.indexOfFirst { !it.favourites && Channel("s", "$on") in it.channels }.takeIf { it >= 0 } ?: 0
        return GuideLines(ranked, group, lists.channels)
    }

    private val lines = mutableStateOf(linesOf())

    private fun cursor(on: Channel?) = GuideCursor(lines, time, on).also { it.read() }

    /** What its source answers to what it wants. */
    private fun GuideCursor.read() = wanted(LINES).let { onRead(GuideRows(it, it.channels.map(GuideSamples::programmesOf))) }

    private fun GuideCursor.keys(vararg keys: GuideKey) = keys.forEach {
        press(it, time.value)
        read()
    }

    @Test
    fun itOpensOnWhatTheChannelShowsNow() {
        val cursor = cursor(channel(11))
        assertEquals(channel(11), cursor.channel)
        assertEquals("Le Quiz du soir", cursor.selected?.title)
        assertEquals(SAMPLE_TIME - 41.minutes - 20.seconds, cursor.window.from)
        assertEquals(150.minutes, cursor.window.until - cursor.window.from)
    }

    /** Only the channels of its group have a line. */
    @Test
    fun itOpensOnTheLineOfTheChannelInItsGroup() {
        assertEquals(listOf(11, 12, 13, 14, 15).map(channel), List(lines.value.size, lines.value::channel))
        assertEquals(1, cursor(channel(12)).line)
        assertEquals(lines.value.groupKey, cursor(channel(12)).group)
        assertEquals("its channel is not there", 0, cursor(channel(1)).line)
        assertEquals("without one", 0, cursor(null).line)
    }

    /** As in the column of the channels of the list, which shows one group too. */
    @Test
    fun upAndDownGoRoundTheGroup() {
        val cursor = cursor(channel(11))
        cursor.keys(GuideKey.UP)
        assertEquals(channel(15), cursor.channel)
        cursor.keys(GuideKey.DOWN)
        assertEquals(channel(11), cursor.channel)
    }

    /** Left goes through the past that can be seen again first, and leaves only where nothing is left on its left. */
    @Test
    fun leftLeavesTheGridWhereNothingIsLeftToReachOnTheLeft() {
        val cursor = cursor(channel(11))
        assertEquals(null, cursor.exitOf(GuideKey.LEFT, time.value))
        cursor.keys(GuideKey.LEFT)
        assertEquals("Cuisine à quatre", cursor.selected?.title)
        assertEquals("the oldest that is known", GuideExit.COLUMN, cursor.exitOf(GuideKey.LEFT, time.value))
        assertEquals(null, cursor.exitOf(GuideKey.RIGHT, time.value))

        cursor.keys(GuideKey.DOWN, GuideKey.DOWN)
        assertEquals("Rugby : le Tournoi", cursor.selected?.title)
        assertEquals("without replay, what is on is the first", GuideExit.COLUMN, cursor.exitOf(GuideKey.LEFT, time.value))
        assertEquals(GuideExit.NEXT_GROUP, cursor.exitOf(GuideKey.NEXT_GROUP, time.value))
        assertEquals(GuideExit.PREVIOUS_GROUP, cursor.exitOf(GuideKey.PREVIOUS_GROUP, time.value))
    }

    @Test
    fun aLineNotReadYetDoesNotLeaveTheGrid() {
        lines.value = linesOf(on = 21)
        val cursor = GuideCursor(lines, time, channel(21))
        assertEquals(null, cursor.exitOf(GuideKey.LEFT, time.value))
        cursor.read()
        assertEquals("read, it has no guide", GuideExit.COLUMN, cursor.exitOf(GuideKey.LEFT, time.value))
    }

    /** Channel + / − : the first line of the next group, at the time the remote was at. */
    @Test
    fun anotherGroupOpensOnItsFirstLineAtTheSameTime() {
        val cursor = cursor(channel(12))
        cursor.keys(GuideKey.RIGHT, GuideKey.RIGHT)
        assertEquals("Face à face", cursor.selected?.title)
        val before = cursor.where
        lines.value = linesOf(on = 21)
        cursor.inAnotherGroup(before, time.value)
        cursor.read()
        assertEquals(0, cursor.line)
        assertEquals(before.time, cursor.where.time)
        cursor.keys(GuideKey.DOWN)
        assertEquals("on at 22:00 on the next line", "The Late News", cursor.selected?.title)
    }

    /** Back from the column: where it was in the group it left, the first line and now in another one. */
    @Test
    fun backFromTheColumnItIsWhereItLeftItsGroup() {
        val cursor = cursor(channel(12))
        cursor.keys(GuideKey.RIGHT)
        cursor.toColumn()
        lines.value = linesOf(on = 1)
        cursor.read()
        assertEquals("the grid of the group under the remote, on what is on", "Questions pour tous", cursor.selected?.title)
        lines.value = linesOf()
        cursor.fromColumn(time.value)
        cursor.read()
        assertEquals(channel(12), cursor.channel)
        assertEquals("Le Grand Débat", cursor.selected?.title)

        cursor.toColumn()
        lines.value = linesOf(on = 1)
        cursor.fromColumn(time.value)
        cursor.read()
        assertEquals(channel(1), cursor.channel)
        assertEquals("Questions pour tous", cursor.selected?.title)
    }

    @Test
    fun itStaysOnItsChannelWhenTheListChanges() {
        val cursor = cursor(channel(12))
        cursor.keys(GuideKey.RIGHT, GuideKey.OK)
        assertTrue(cursor.isSheetOpen)

        lines.value = linesOf(GuideSamples.channels.filter { it.number !in setOf(1, 2, 11) }, favourites = listOf(4, 5), on = 12)
        cursor.read()
        assertEquals(channel(12), cursor.channel)
        assertEquals("Le Grand Débat", cursor.selected?.title)
        assertTrue("its sheet stays", cursor.isSheetOpen)

        lines.value = linesOf(GuideSamples.channels.filter { it.number !in setOf(11, 12) }, favourites = emptyList(), on = 13)
        cursor.read()
        assertFalse("the sheet of a channel that is gone", cursor.isSheetOpen)
        assertEquals("near its place", channel(14), cursor.channel)

        lines.value = linesOf(emptyList(), favourites = emptyList())
        assertNull(cursor.channel)
        assertNull(cursor.selected)
        cursor.keys(GuideKey.DOWN, GuideKey.OK, GuideKey.NEXT_GROUP)
        assertNull(cursor.channel)
    }

    @Test
    fun itWantsTheLinesShownAndAFewAround() {
        lines.value = linesOf(List(30) { ListedSample(100 + it, "Channel $it", "FR", null) }, favourites = emptyList(), on = 115)
        val cursor = GuideCursor(lines, time, Channel("s", "115"))
        assertEquals(11, cursor.firstLine(LINES))
        val wanted = cursor.wanted(LINES)
        assertEquals((8..22).map(lines.value::channel), wanted.channels)
        assertTrue(wanted.from < cursor.window.from && wanted.until > cursor.window.until)
    }

    @Test
    fun theWindowGoesWithTheCursorIntoThePastThatCanBeSeenAgain() {
        val cursor = cursor(channel(11))
        val opened = cursor.window
        cursor.keys(GuideKey.LEFT)
        assertEquals("Cuisine à quatre", cursor.selected?.title)
        assertTrue(cursor.window.from < opened.from)
        cursor.keys(GuideKey.DOWN)
        assertEquals("the same hour on the next channel", "Le 19 h", cursor.selected?.title)
        cursor.keys(GuideKey.DOWN)
        assertEquals("what is on, where nothing can be seen again", "Rugby : le Tournoi", cursor.selected?.title)
    }

    @Test
    fun aLineNotReadYetIsNotOneWithoutAGuide() {
        lines.value = linesOf(on = 21)
        val cursor = GuideCursor(lines, time, channel(21))
        assertFalse(cursor.isRead)
        cursor.read()
        assertTrue(cursor.isRead)
        assertNull(cursor.selected)
        cursor.keys(GuideKey.OK)
        assertFalse(cursor.isSheetOpen)
    }

    /** A reading that another jump left behind shows nothing of its day. */
    @Test
    fun aDayIsShownOnceItIsReadAndNotTheOneLeftBehind() {
        fun guideOf(at: GuideWindow) = GuideRows(at, at.channels.map { listOf(listed(-11, 19, "Today"), listed(DAY - 11, DAY + 19, "Tomorrow"), listed(2 * DAY - 11, 2 * DAY + 19, "After")) })
        val cursor = cursor(channel(11))
        cursor.onRead(guideOf(cursor.wanted(LINES)))
        assertEquals("Today", cursor.selected?.title)

        cursor.jump(forward = true, time.value)
        val tomorrow = cursor.wanted(LINES)
        assertNull(cursor.selected)
        assertFalse("it is not said to have no guide", cursor.isRead)
        cursor.jump(forward = true, time.value)
        cursor.onRead(guideOf(tomorrow))
        assertNull(cursor.selected)
        cursor.onRead(guideOf(cursor.wanted(LINES)))
        assertEquals("After", cursor.selected?.title)
        assertTrue(cursor.isRead)
        assertEquals("the window is that of the day", 48.hours, cursor.window.from - (SAMPLE_TIME - 41.minutes - 20.seconds))
    }

    /** On a channel that cannot go back, the day asked for on another one is not waited for. */
    @Test
    fun aDayThatIsStillReadIsLeftForAChannelThatCannotGoBack() {
        val cursor = cursor(channel(12))
        cursor.jump(forward = false, time.value)
        assertNull(cursor.selected)
        val yesterday = cursor.window
        cursor.keys(GuideKey.DOWN)
        assertEquals("Rugby : le Tournoi", cursor.selected?.title)
        assertTrue(cursor.isRead)
        cursor.keys(GuideKey.UP)
        assertTrue("the day is kept for the others", (cursor.window.from - yesterday.from).absoluteValue <= 30.minutes)
    }

    @Test
    fun aDayThatIsStillReadIsLeftWhenItsChannelIsGone() {
        val cursor = cursor(channel(11))
        cursor.jump(forward = false, time.value)
        lines.value = linesOf(GuideSamples.channels.filter { it.number !in setOf(11, 12, 14) }, favourites = emptyList(), on = 13)
        cursor.read()
        assertTrue(cursor.isRead)
        assertTrue("on what is on", time.value >= cursor.window.from && time.value < cursor.window.until)
    }

    private companion object {
        const val LINES = 9
        const val DAY = 24 * 60
    }
}
