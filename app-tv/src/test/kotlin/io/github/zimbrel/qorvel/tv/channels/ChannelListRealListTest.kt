package io.github.zimbrel.qorvel.tv.channels

import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.CHANNELS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.GROUPS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.PROGRAMMES
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.BACK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.DOWN
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.LEFT
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.NEXT_GROUP
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.OK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.PREVIOUS_GROUP
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.RIGHT
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.UP
import io.github.zimbrel.qorvel.tv.guide.GuideProgramme
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.NOW
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What [SampleChannels] never shows: a list or a guide that changes while it is read, holes, empty groups, a guide
 * longer than the evening. Nothing leads to an empty place: Right stays on a channel without a guide,
 * Channel + / − skip a group without channels, and a hole in the guide selects the next programme, not the first one.
 */
class ChannelListRealListTest {

    private val favourites = ChannelGroup("FAV", listOf("news", "sport"), favourites = true)
    private val belgium = ChannelGroup("BE", listOf("one", "news", "two"))
    private val france = ChannelGroup("FR", listOf("sport", "three"))
    private val groups = listOf(favourites, belgium, france)

    private fun programme(start: Long, end: Long) = GuideProgramme(start, end)

    /** Half-hours from three days before now to three days after, replayable for seven days. */
    private val longGuide = ChannelProgrammes(
        List(6 * 48) { at(0) + (it - 3 * 48) * HALF_HOUR }.map { programme(it, it + HALF_HOUR) },
        replayFrom = NOW - 7 * 48 * HALF_HOUR,
    )

    private fun step(
        state: ChannelListState<String>, key: ChannelListKey, on: List<ChannelGroup<String>>, guide: ChannelProgrammes?, now: Long,
    ) = stepChannelList(on, state, key, now, programmesOf = { guide })

    private fun ChannelListState<String>.press(
        vararg keys: ChannelListKey, on: List<ChannelGroup<String>> = groups, guide: ChannelProgrammes? = longGuide, now: Long = NOW,
    ) = keys.fold(this) { state, key -> step(state, key, on, guide, now).also { assertNull("$key", it.outcome) }.state }

    private fun ChannelListState<String>.outcome(key: ChannelListKey, guide: ChannelProgrammes? = longGuide, now: Long = NOW) =
        step(this, key, groups, guide, now).outcome

    private fun ChannelListState<String>.seen(on: List<ChannelGroup<String>> = groups): Pair<String, String?>? =
        positionIn(on)?.let { on[it.group].key to it.channel?.let { channel -> on[it.group].channels[channel] } }

    private fun opened(channel: String = "news") = openChannelList(channel, COUNTRY)

    @Test
    fun theOrderReceivedIsKept() {
        val provider = listOf(ChannelGroup("BE", listOf("10 Zebra", "2 Alpha", "7 Mid")), ChannelGroup("AT", listOf("3", "1")))
        var state = openChannelList("10 Zebra", COUNTRY)
        val visited = List(4) { state.seen(provider)?.second.also { state = state.press(DOWN, on = provider) } }
        assertEquals("round its group", listOf("10 Zebra", "2 Alpha", "7 Mid", "10 Zebra"), visited)
    }

    @Test
    fun withoutFavouritesTheChannelOpensInItsGroupEvenTheFirst() {
        // The first group is not always the favourites: there may be none.
        val countries = listOf(belgium, ChannelGroup("FR", listOf("news", "three")))
        assertEquals("BE" to "news", opened().seen(countries))
    }

    @Test
    fun aChannelThatIsOnlyAFavouriteOpensThere() {
        assertEquals("FAV" to "sport", opened("sport").seen(listOf(favourites, belgium)))
    }

    @Test
    fun theSelectionStaysOnTheChannelWhenOthersArriveBeforeIt() {
        val state = opened().press(LEFT, RIGHT)
        val refreshed = listOf(favourites, belgium.copy(channels = listOf("new") + belgium.channels), france)
        assertEquals("BE" to "news", state.seen(refreshed))
        assertEquals("BE" to "two", state.press(DOWN, on = refreshed).seen(refreshed))
    }

    @Test
    fun aChannelGoneFromItsGroupLeavesTheRemoteInIt() {
        val state = opened().press(PREVIOUS_GROUP)
        assertEquals("FAV" to "news", state.seen())
        assertEquals("at its row there", "FAV" to "sport", state.seen(listOf(favourites.copy(channels = listOf("sport")), belgium, france)))
    }

    @Test
    fun theRowThatTookThePlaceOfALostChannelIsSelected() {
        val state = opened("one").press(UP, DOWN)
        assertEquals("BE" to "one", state.seen())
        assertEquals("BE" to "news", state.seen(listOf(favourites, belgium.copy(channels = listOf("news", "two")), france)))
        val last = opened("three").press(DOWN)
        assertEquals("FR" to "sport", last.seen(listOf(favourites, belgium, france.copy(channels = listOf("sport")))))
    }

    @Test
    fun theColumnOfGroupsStaysOnTheGroupWhoseChannelIsLost() {
        val state = opened("sport").press(LEFT)
        assertEquals("FR" to "three", state.seen(listOf(favourites, belgium, france.copy(channels = listOf("three")))))
    }

    @Test
    fun aGroupWithoutChannelsIsChosenInItsColumnAndSkippedByChannelPlusAndMinus() {
        val mine = listOf(favourites, ChannelGroup<String>("M0", emptyList()), belgium, france)
        val empty = opened().press(LEFT, UP, on = mine)
        assertEquals("M0" to null, empty.seen(mine))
        assertEquals(empty, empty.press(RIGHT, OK, on = mine))
        assertEquals("FAV" to "news", empty.press(UP, on = mine).seen(mine))
        assertEquals("BE" to "one", empty.press(DOWN, on = mine).seen(mine))
        assertEquals("BE" to "one", empty.press(NEXT_GROUP, on = mine).seen(mine))
        assertEquals("FAV" to "news", opened().press(PREVIOUS_GROUP, on = mine).seen(mine))
        assertEquals("BE" to "one", opened().press(PREVIOUS_GROUP, NEXT_GROUP, on = mine).seen(mine))
        val filled = listOf(favourites, ChannelGroup("M0", listOf("two")), belgium, france)
        assertEquals("M0" to "two", empty.seen(filled))
    }

    @Test
    fun anEmptyListLetsEveryKeyThrough() {
        for (on in listOf(emptyList(), listOf(ChannelGroup<String>("M0", emptyList())))) {
            for (focus in ChannelListFocus.entries) {
                for (key in ChannelListKey.entries) step(opened().copy(focus = focus), key, on, null, NOW)
            }
            assertNull(opened().seen(on))
            assertEquals(ChannelListOutcome.Close, step(opened(), BACK, on, null, NOW).outcome)
        }
    }

    @Test
    fun theProgrammesGoFromThreeHoursBeforeNowToFourHoursAfter() {
        val onAir = opened().press(RIGHT)
        // 17:41 is in the 17:30 programme, 00:41 in the 00:30 one.
        assertEquals(at(17, 30), onAir.press(*Array(20) { UP }).programmeStart)
        assertEquals(at(24, 30), onAir.press(*Array(20) { DOWN }).programmeStart)
        // A programme that ends or starts right on a bound is out.
        val bounds = ChannelProgrammes(
            listOf(programme(at(17), at(17, 41)), programme(at(17, 41), at(24, 41)), programme(at(24, 41), at(25))), replayFrom = null,
        )
        assertEquals(listOf(programme(at(17, 41), at(24, 41))), bounds.listed(NOW))
    }

    @Test
    fun rightStaysOnAChannelWithoutAGuide() {
        val state = opened().press(LEFT, RIGHT)
        assertEquals(PROGRAMMES, state.press(RIGHT).focus)
        val old = ChannelProgrammes(listOf(programme(at(8), at(9))), null)
        for (guide in listOf(ChannelProgrammes(emptyList(), null), old)) assertEquals(state, state.press(RIGHT, guide = guide))
    }

    @Test
    fun aGuideNotReadYetOpensTheProgrammesAndOkWaitsForIt() {
        val waiting = opened().press(RIGHT, UP, DOWN, OK, guide = null)
        assertEquals(PROGRAMMES, waiting.focus)
        assertEquals(programme(at(20, 30), at(21)), longGuide.selectedBy(waiting, NOW))
        assertEquals(ChannelListOutcome.Play("news"), waiting.outcome(OK))
        for (key in listOf(LEFT, BACK)) {
            assertEquals(CHANNELS, waiting.press(key, guide = ChannelProgrammes(emptyList(), null)).focus)
        }
    }

    @Test
    fun aHoleInTheGuideSelectsTheNextProgramme() {
        val hole = ChannelProgrammes(listOf(programme(at(19), at(20)), programme(at(21), at(22))), replayFrom = at(0))
        val state = opened().press(RIGHT, guide = hole)
        assertEquals(at(21), hole.selectedBy(state, NOW)?.start)
        assertEquals(ChannelListOutcome.Remind("news", programme(at(21), at(22))), state.outcome(OK, guide = hole))
        assertEquals(at(19), hole.selectedBy(state.press(UP, guide = hole), NOW)?.start)
        val ended = ChannelProgrammes(hole.programmes.take(1), hole.replayFrom)
        assertEquals("nothing left to come", at(19), ended.selectedBy(state, NOW)?.start)
    }

    @Test
    fun overlappingProgrammesAreAllReachedBothWays() {
        val starts = listOf(at(19), at(20), at(20, 30), at(21))
        val overlapping = ChannelProgrammes(
            listOf(programme(at(19), at(20)), programme(at(20), at(22)), programme(at(20, 30), at(21)), programme(at(21), at(22))),
            replayFrom = null,
        )
        var state = opened().press(RIGHT, DOWN, guide = overlapping)
        val walk = { key: ChannelListKey ->
            List(4) { overlapping.selectedBy(state, NOW)?.start.also { state = state.press(key, guide = overlapping) } }
        }
        assertEquals(starts.reversed(), walk(UP))
        assertEquals(starts, walk(DOWN))
    }

    @Test
    fun theProgrammeOnAirFollowsTheClockAndAChosenOneStays() {
        val later = NOW + HALF_HOUR
        val onAir = opened().press(RIGHT, DOWN, UP)
        assertEquals(at(21), longGuide.selectedBy(onAir, later)?.start)
        assertEquals(ChannelListOutcome.Play("news"), onAir.outcome(OK, now = later))
        val chosen = opened().press(RIGHT, DOWN)
        assertEquals(ChannelListOutcome.Play("news"), chosen.outcome(OK, now = later))
        assertEquals(
            "ended since", ChannelListOutcome.Replay("news", programme(at(21), at(21, 30))), chosen.outcome(OK, now = later + HALF_HOUR),
        )
    }

    @Test
    fun aProgrammeOlderThanTheCatchUpIsNotReplayed() {
        val past = opened().press(RIGHT, UP, UP)
        assertEquals(at(19, 30), past.programmeStart)
        assertNull(past.outcome(OK, guide = longGuide.copy(replayFrom = at(19, 31))))
        assertEquals(
            ChannelListOutcome.Replay("news", programme(at(19, 30), at(20))),
            past.outcome(OK, guide = longGuide.copy(replayFrom = at(19, 30))),
        )
    }

    @Test
    fun aChosenProgrammeThatLeavesTheListGivesWayToTheOneOnAir() {
        val past = opened().press(RIGHT, UP, UP)
        val replaced = longGuide.copy(programmes = longGuide.programmes.filter { it.start != at(19, 30) })
        assertEquals(at(20, 30), replaced.selectedBy(past, NOW)?.start)
        assertEquals(at(23), longGuide.selectedBy(past, at(23, 10))?.start)
    }

    @Test
    fun okPlaysNothingOnceTheListIsEmpty() {
        for (state in listOf(opened().press(DOWN), opened().press(RIGHT), opened().press(RIGHT, UP))) {
            assertEquals("${state.focus}", ChannelListStep(state), step(state, OK, emptyList(), longGuide, NOW))
        }
    }

    @Test
    fun okActsOnTheRowThatTookThePlaceOfAChannelLostInItsProgrammes() {
        val state = opened("three").press(RIGHT, UP)
        val shortened = listOf(favourites, belgium, france.copy(channels = listOf("sport")))
        val selected = checkNotNull(longGuide.selectedBy(state, NOW))
        assertEquals("FR" to "sport", state.seen(shortened))
        assertEquals(ChannelListOutcome.Replay("sport", selected), step(state, OK, shortened, longGuide, NOW).outcome)
    }

    @Test
    fun theGroupLeftEmptyWhileItsChannelsAreReadIsLeft() {
        val state = opened("three").press(DOWN)
        val emptied = listOf(favourites, belgium, france.copy(channels = emptyList()))
        assertEquals("the channel, in the group its number gives it", "FAV" to "sport", state.seen(emptied))
        assertEquals("FR" to null, state.press(LEFT).seen(emptied))
        assertEquals(GROUPS, state.press(LEFT).press(RIGHT, on = emptied).focus)
    }

    private companion object {
        const val HALF_HOUR = 30 * 60_000L
    }
}
