package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.CHANNELS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.GROUPS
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
        assertFalse(MenuAction.MOVE in entries)
        val state = OrganizeState(ChannelListState(COUNTRY, CHANNELS, HEXA, recent.key), OrganizeMode.Menu(MenuAction.HIDE))
        val hiding = checkNotNull(stepOrganize(content, state, OK, NOW).state.menuIn(content)).entries
        assertFalse(MenuAction.HIDE_GROUP in hiding)
        assertTrue(MenuAction.HIDE_CHANNEL in hiding)
        assertTrue(MenuAction.ADD_FAVOURITE in entries || MenuAction.REMOVE_FAVOURITE in entries)
        assertTrue(MenuAction.SELECT_MANY in entries)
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
