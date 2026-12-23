package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChannelListReducerTest {
    private val start = ChannelListState<String>()

    @Test
    fun oneGroupIsOpenAtATime() {
        val a = start.toggled("a")
        assertEquals("a", a.open)
        assertEquals("b", a.toggled("b").open)
        assertNull(a.toggled("a").open)
    }

    @Test
    fun anotherRankingShutsEverything() {
        val busy = start.toggled("a").programmesFor("ch")
        val ranked = busy.ranked(ChannelRanking.THEME)
        assertEquals(ChannelRanking.THEME, ranked.ranking)
        assertNull(ranked.open)
        assertNull(ranked.programmesOf)
        assertSame(busy, busy.ranked(busy.ranking))
    }

    @Test
    fun backPutsAwayTheProgrammesThenTheGroupThenLeaves() {
        var state = start.toggled("a").programmesFor("ch")
        val first = state.back()
        assertNull(first.first.programmesOf)
        assertEquals("a", first.first.open)
        assertFalse(first.second)
        state = first.first
        val second = state.back()
        assertNull(second.first.open)
        assertFalse(second.second)
        assertTrue(second.first.back().second)
    }

    @Test
    fun theProgrammesTakeTheListsPlaceUnder840dpAndStandBesideItBeyond() {
        assertTrue(programmesOverList(839f))
        assertFalse(programmesOverList(840f))
    }
}
