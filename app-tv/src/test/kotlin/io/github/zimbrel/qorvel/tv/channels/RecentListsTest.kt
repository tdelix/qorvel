package io.github.zimbrel.qorvel.tv.channels

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The channels watched last, a group the app makes as the list is shown: right after the favourites, in every ranking. */
class RecentListsTest {

    private val samples = listOf(
        ListedSample(1, "Alpha", "FR", "news"),
        ListedSample(2, "Bravo", "FR", "sport"),
        ListedSample(3, "Charlie", "BE", "news"),
        ListedSample(4, "Delta", "BE", "kids"),
    )

    private fun channel(number: Int) = Channel("s", "$number")

    private fun keysOf(lists: ChannelLists, ranking: ChannelRanking) = lists.of(ranking).groups.map { it.key }

    @Test
    fun itComesRightAfterTheFavouritesInEveryRanking() {
        val lists = listsOf(samples, favourites = listOf(4), personal = mapOf("Evening" to listOf(1))).withRecent(listOf(3, 1).map(::channel))

        ChannelRanking.entries.forEach { ranking ->
            val ranked = lists.of(ranking)
            assertEquals(ranking.name, OrderContainer.Recent.encode(), ranked.groups[1].key)
            assertEquals(OrderContainer.Recent, ranked.container(1))
            assertEquals(listOf(3, 1).map(::channel), ranked.groups[1].channels)
            assertTrue(ranked.groups[1].recent)
            assertTrue(ranked.groups[0].favourites)
            assertTrue(ranked.groups[2].personal)
        }
    }

    @Test
    fun firstWithoutFavourites() {
        val lists = listsOf(samples).withRecent(listOf(channel(2)))
        assertEquals(OrderContainer.Recent.encode(), keysOf(lists, ChannelRanking.COUNTRY).first())
    }

    @Test
    fun withoutAnyChannelToShowThereIsNone() {
        val read = listsOf(samples)
        assertSame(read, read.withRecent(emptyList()))
        assertSame("not in the list", read, read.withRecent(listOf(Channel("s", "9"))))
    }

    @Test
    fun theListsStillTellWhetherTheNumbersAreShown() = listOf(true, false).forEach { shows ->
        val lists = listsOf(samples, showsNumbers = shows)
        assertEquals(shows, lists.showsNumbers)
        assertEquals(shows, lists.withRecent(listOf(channel(2))).showsNumbers)
    }

    /** Locked again, an adult channel leaves the list that is read then, and the channels watched last with it, their number too. */
    @Test
    fun whatTheListNoLongerShowsLeavesIt() {
        val watched = listOf(4, 2).map(::channel)
        val unlocked = listsOf(samples).withRecent(watched)
        assertEquals(2, unlocked.of(ChannelRanking.THEME).groups.first().channels.size)

        val locked = listsOf(samples, channels = { it - channel(4) }).withRecent(watched)
        assertEquals(listOf(channel(2)), locked.of(ChannelRanking.THEME).groups.first().channels)
        assertFalse(listsOf(samples, channels = { it - channel(4) - channel(2) }).withRecent(watched).of(ChannelRanking.THEME).groups.any { it.recent })
    }

    /** The list opens where it did before: on the first channel of the source in a group of its own. */
    @Test
    fun theListNeverOpensOnIt() {
        val lists = listsOf(samples).withRecent(listOf(channel(3)))
        ChannelRanking.entries.forEach { ranking ->
            val (group, first) = checkNotNull(lists.of(ranking).firstOf("s"))
            assertFalse(ranking.name, group == OrderContainer.Recent.encode())
            assertEquals(listsOf(samples).of(ranking).firstOf("s"), group to first)
        }
    }

    /** A channel found, reminded or typed goes with its own group, not with those watched last. */
    @Test
    fun aChannelWithoutAGroupGoesWithItsOwn() {
        val groups = listsOf(samples).withRecent(listOf(channel(3))).of(ChannelRanking.COUNTRY).groups
        val home = checkNotNull(groups.rowOf(channel(3), null))
        assertEquals("country/BE", groups[home.group].key)
        assertEquals(OrderContainer.Recent.encode(), groups[checkNotNull(groups.rowOf(channel(3), OrderContainer.Recent.encode())).group].key)
    }

    /** Its country hidden, a channel kept by a group of the user is in no group of the provider: it goes with that group still. */
    @Test
    fun aChannelOnlyTheUserKeepsGoesWithTheirGroup() {
        val recent = ChannelGroup(OrderContainer.Recent.encode(), listOf(9), recent = true)
        val evening = ChannelGroup("M1", listOf(9), personal = true)
        val france = ChannelGroup("FR", listOf(1))
        val groups = listOf(recent, evening, france)
        assertEquals(1, groups.homeOf(9))
        assertEquals(1, groups.rowOf(9, null)?.group)
    }

    /** A list that lost the channel under the remote goes on from the first group with a channel, which is not that of those watched last. */
    @Test
    fun aListThatLostItsChannelGoesOnFromAGroupOfItsOwn() {
        val groups = listOf(ChannelGroup(OrderContainer.Recent.encode(), listOf(1), recent = true), ChannelGroup("FR", listOf(1, 2)))
        assertEquals(ChannelListPosition(1, 0), groups.firstWithChannels())
        assertEquals(ChannelListPosition(1, 0), ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, 7, "gone").positionIn(groups))
    }

    @Test
    fun theSearchIsThatOfTheList() {
        val read = listsOf(samples)
        assertSame(read.search, read.withRecent(listOf(channel(3))).search)
    }
}
