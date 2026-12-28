package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.CHANNELS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.GROUPS
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.BACK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.MENU
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.OK
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.SampleChannels
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.ARENA_2
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.HEXA
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.NOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The channels watched last are in the order they were watched: their group is neither moved, renamed, hidden nor ticked. */
class RecentOrganizeTest {

    private val recent = ChannelGroup("recent", listOf(HEXA, ARENA_2), recent = true)
    private val groups = SampleOrganization().groups(COUNTRY).let { listOf(it.first(), recent) + it.drop(1) }
    private val content = OrganizedList(groups, emptyList(), SampleChannels::placeOf, { null })

    private fun opened(channel: Int?, focus: ChannelListFocus): List<MenuEntry> {
        val state = OrganizeState(ChannelListState(COUNTRY, focus, channel ?: recent.channels.first(), recent.key))
        return checkNotNull(stepOrganize(content, state, MENU, NOW).state.menuIn(content)).entries
    }

    @Test
    fun itsGroupMenuOnlyMakesAGroupOrShowsWhatIsHidden() {
        assertEquals(listOf(MenuAction.NEW_GROUP, MenuAction.NEW_PLAYLIST, MenuAction.HIDDEN_ITEMS), opened(null, GROUPS))
    }

    /** Its order is that of the time: a channel there does not move, but stays a channel like any other. */
    @Test
    fun aChannelThereIsNeitherMovedNorItsGroupHidden() {
        val entries = opened(HEXA, CHANNELS)
        assertEquals(MenuAction.REMOVE_FROM_RECENT, entries.first())
        assertEquals("what hides takes one line", listOf(MenuAction.HIDE), entries.filter { it == MenuAction.HIDE || it in HIDINGS })
        assertFalse(MenuAction.MOVE in entries)
        val state = OrganizeState(ChannelListState(COUNTRY, CHANNELS, HEXA, recent.key), OrganizeMode.Menu(MenuAction.HIDE))
        val hiding = checkNotNull(stepOrganize(content, state, OK, NOW).state.menuIn(content)).entries
        assertFalse(MenuAction.HIDE_GROUP in hiding)
        assertTrue(MenuAction.HIDE_CHANNEL in hiding)
        assertTrue(MenuAction.ADD_FAVOURITE in entries || MenuAction.REMOVE_FAVOURITE in entries)
        assertTrue(MenuAction.SELECT_MANY in entries)
    }

    /** The menu of the app offers what the writer knows alone. */
    @Test
    fun takingAChannelOutOfItIsWritten() {
        assertTrue(MenuAction.REMOVE_FROM_RECENT in GestureWriter.ACTIONS)
    }

    @Test
    fun itIsNotTicked() {
        val state = OrganizeState(ChannelListState(COUNTRY, GROUPS, HEXA, recent.key), mode = OrganizeMode.Selecting())
        assertEquals(Selection<Int>(), stepOrganize(content, state, OK, NOW).state.ticked)
    }

    @Test
    fun whatIsTickedThereDoesNotMoveTogether() {
        val actions = batchActions(Selection(channels = setOf(HEXA, ARENA_2)), groups, here = recent)
        assertFalse(BatchAction.MOVE in actions)
        assertTrue(BatchAction.HIDE in actions)
    }

    private fun taken(vararg keys: ChannelListKey, from: OrganizeState<Int>, content: OrganizedList<Int> = this.content): OrganizeStep<Int> =
        keys.fold(OrganizeStep(from)) { step, key -> stepOrganize(content, step.state, key, NOW) }

    private fun on(channel: Int) = OrganizeState(ChannelListState(COUNTRY, CHANNELS, channel, recent.key))

    @Test
    fun aChannelLeavesItByTheFirstEntryAndBackTakesItBack() {
        assertEquals(MenuAction.REMOVE_FROM_RECENT, opened(HEXA, CHANNELS).first())
        val removal = OrganizeGesture.RemoveFromRecent(setOf(HEXA))
        val step = taken(MENU, OK, from = on(HEXA))
        assertEquals(removal, step.gesture)
        assertEquals("on the next one, in the same group", ARENA_2 to recent.key, step.state.list.channel to step.state.list.group)
        val back = taken(BACK, from = step.state)
        assertEquals(OrganizeGesture.Undo(removal), back.gesture)
        assertEquals(on(HEXA).list, back.state.list)
    }

    /** The group goes with its last channel: the remote is on a line that stays. */
    @Test
    fun theLastOneLeavesTheRemoteInTheNextGroup() {
        val alone = groups.toMutableList().also { it[1] = recent.copy(channels = listOf(HEXA)) }
        val step = taken(MENU, OK, from = on(HEXA), content = OrganizedList(alone, emptyList(), SampleChannels::placeOf, { null }))
        assertEquals(alone[2].key to CHANNELS, step.state.list.group to step.state.list.focus)
    }

    @Test
    fun nothingElsewhereTakesAChannelOutOfIt() {
        val own = groups.first { !it.recent && HEXA in it.channels }
        val state = OrganizeState(ChannelListState(COUNTRY, CHANNELS, HEXA, own.key))
        assertFalse(MenuAction.REMOVE_FROM_RECENT in checkNotNull(taken(MENU, from = state).state.menuIn(content)).entries)
        assertFalse(BatchAction.REMOVE_FROM_RECENT in batchActions(Selection(channels = setOf(HEXA)), groups, here = own))
    }

    @Test
    fun whatIsTickedThereLeavesItTogether() {
        val ticked = Selection(channels = setOf(HEXA, ARENA_2))
        assertEquals(BatchAction.REMOVE_FROM_RECENT, batchActions(ticked, groups, here = recent).first())
        val selecting = on(HEXA).copy(mode = OrganizeMode.Selecting(), ticked = ticked)
        val step = taken(MENU, OK, from = selecting)
        val removal = OrganizeGesture.RemoveFromRecent(setOf(HEXA, ARENA_2))
        assertEquals(removal, step.gesture)
        assertFalse(step.state.list.group == recent.key)
        val back = taken(BACK, from = step.state)
        assertEquals(OrganizeGesture.Undo(removal) to ticked, back.gesture to back.state.ticked)
    }

    /** From its line in the column of the groups, which goes with its last channel: the remote goes on to the next one. */
    @Test
    fun allOfThemTakenOutFromTheirLineLeaveTheRemoteOnTheNextOne() {
        fun onItsLine(vararg ticked: Int) =
            OrganizeState(ChannelListState(COUNTRY, GROUPS, HEXA, recent.key), OrganizeMode.Selecting(), ticked = Selection(channels = ticked.toSet()))
        val some = taken(MENU, OK, from = onItsLine(HEXA))
        assertEquals(OrganizeGesture.RemoveFromRecent(setOf(HEXA)), some.gesture)
        assertEquals("one is left", recent.key to GROUPS, some.state.list.group to some.state.list.focus)
        val all = onItsLine(HEXA, ARENA_2)
        val step = taken(MENU, OK, from = all)
        val removal = OrganizeGesture.RemoveFromRecent(setOf(HEXA, ARENA_2))
        assertEquals(removal, step.gesture)
        assertEquals(groups[2].key to GROUPS, step.state.list.group to step.state.list.focus)
        val back = taken(BACK, from = step.state)
        assertEquals(OrganizeGesture.Undo(removal), back.gesture)
        assertEquals(all, back.state)
    }

    /** A group moved goes among those of the provider: the channels watched last are not one of them. */
    @Test
    fun aGroupMovedDoesNotGoAmongThem() {
        val own = groups[2]
        val state = OrganizeState(ChannelListState(COUNTRY, GROUPS, own.channels.first(), own.key), mode = OrganizeMode.Moving())
        val place = checkNotNull(state.moveIn(groups))
        assertEquals(groups.count { !it.favourites && !it.personal && !it.recent }, place.count)
        assertEquals(0, place.from)
    }
}
