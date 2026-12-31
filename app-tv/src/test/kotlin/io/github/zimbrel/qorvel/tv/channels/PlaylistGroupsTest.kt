package io.github.zimbrel.qorvel.tv.channels

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the remote goes on by itself in a list that has playlists, which come first and may keep channels that are gone. */
class PlaylistGroupsTest {

    private val evening = ChannelGroup("P1", listOf(9, 1), playlist = true, missing = setOf(9))
    private val mine = ChannelGroup("M1", listOf(1), personal = true)
    private val france = ChannelGroup("FR", listOf(2, 3))
    private val groups = listOf(evening, mine, france)

    /** Its country hidden, a channel that a group of the user keeps goes with that group, not with a list that was first made for something else. */
    @Test
    fun aChannelGoesWithAPlaylistOnlyWhenNoGroupHasIt() {
        assertEquals(1, groups.homeOf(1))
        assertEquals(0, listOf(evening, france).homeOf(1))
        assertNull("one that is gone has no home", groups.homeOf(9))
    }

    @Test
    fun aListThatLostItsChannelGoesOnFromAGroup() {
        assertEquals(ChannelListPosition(1, 0), groups.firstWithChannels())
        assertEquals(ChannelListPosition(1, 0), ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, 7, "gone").positionIn(groups))
        assertEquals("nothing else is left", ChannelListPosition(0, 0), listOf(evening).firstWithChannels())
    }
}
