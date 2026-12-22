package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.overlay.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** The order of the channels watched last does not move under the remote: it is read as the list or the guide opens. */
class RecentOrderTest {

    private val a = listOf(Channel("s", "a"))
    private val ba = listOf(Channel("s", "b"), Channel("s", "a"))
    private val cba = listOf(Channel("s", "c")) + ba

    @Test
    fun theListAtStartShowsWhatWasReadBeforeIt() {
        assertSame(a, RecentOrder(a).at(isBrowsing = true, latest = a))
    }

    /** A channel kept 5 s in the window of the list counts as watched; the line under the remote stays where it is. */
    @Test
    fun whileTheListOrTheGuideStaysOpenItDoesNotMove() {
        val order = RecentOrder(a)
        order.at(isBrowsing = true, latest = a)
        assertSame(a, order.at(isBrowsing = true, latest = ba))
        assertSame("from the list to the guide", a, order.at(isBrowsing = true, latest = cba))
    }

    /** Zapping round the channels watched last goes in the order they had in the list. */
    @Test
    fun onTheWholeScreenItDoesNotMoveEither() {
        val order = RecentOrder(a)
        order.at(isBrowsing = true, latest = a)
        assertSame(a, order.at(isBrowsing = false, latest = ba))
        assertSame(a, order.at(isBrowsing = false, latest = cba))
    }

    /** Clearing them from the settings, which open over the list, empties the group as the settings close. */
    @Test
    fun anEmptyHistoryEmptiesTheGroupEvenWhileTheListStaysOpen() {
        val order = RecentOrder(ba)
        order.at(isBrowsing = true, latest = ba)
        assertEquals(emptyList<Channel>(), order.at(isBrowsing = true, latest = emptyList()))
        // Watching again does not move a line under the remote.
        assertEquals(emptyList<Channel>(), order.at(isBrowsing = true, latest = a))
        order.at(isBrowsing = false, latest = a)
        assertEquals(a, order.at(isBrowsing = true, latest = a))
    }

    @Test
    fun itIsReadAgainAsTheListOrTheGuideOpens() {
        val order = RecentOrder(a)
        order.at(isBrowsing = true, latest = a)
        order.at(isBrowsing = false, latest = ba)
        assertEquals(cba, order.at(isBrowsing = true, latest = cba))
        assertSame("then kept", cba, order.at(isBrowsing = true, latest = ba))
    }

    /** What plays on the whole screen at start, from where the screens were left, is read again once the list opens. */
    @Test
    fun startingOnTheWholeScreenReadsItAsTheListOpens() {
        val order = RecentOrder(a)
        assertSame(a, order.at(isBrowsing = false, latest = ba))
        assertSame(cba, order.at(isBrowsing = true, latest = cba))
    }
}
