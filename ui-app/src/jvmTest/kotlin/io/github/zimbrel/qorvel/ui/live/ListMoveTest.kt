package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Channels moved together within their group, before anything is written. */
class ListMoveTest {
    private fun channel(key: Char) = Channel("s", "$key")
    private fun group(keys: String) = LiveGroup(Country("FR").encode(), null, keys.map { LiveChannel(channel(it), "$it") })
    private fun moving(keys: String, moved: String) = assertNotNull(ListMove.of(group(keys), moved.map(::channel).toSet()))
    private val ListMove.keys get() = shown.joinToString("") { it.name.orEmpty() }

    private fun ListMove.channels(groups: List<LiveGroup>) = gesture(groups) as OrganizeGesture.MoveChannels<Channel>

    private fun of(container: OrderContainer) = LiveGroup(container.encode(), null, emptyList())

    @Test
    fun groupsGoTogetherAmongThoseOfTheirKind() {
        val (france, belgium, spain) = listOf("FR", "BE", "ES").map { of(Country(it)) }
        val mine = listOf("a", "b").map { of(PersonalGroup(it)) }
        val all = listOf(of(OrderContainer.Favourites), of(OrderContainer.Recent)) + mine + listOf(france, belgium, spain)
        val move = assertNotNull(ListMove.ofGroups(all, setOf(spain.key)))
        assertEquals(listOf(france, belgium, spain), move.shown)
        assertEquals(OrganizeGesture.MoveGroups(listOf(spain.key), after = france.key, before = belgium.key), move.up().gesture(all))
        assertEquals(OrganizeGesture.MoveGroups(listOf(spain.key), after = null, before = belgium.key), move.first().gesture(all - france), "one gone since leaves its place to the next")
        assertFalse(move.isWholeIn(all - spain))
        assertEquals(mine, assertNotNull(ListMove.ofGroups(all, setOf(mine[1].key))).shown)
        assertNull(ListMove.ofGroups(all, setOf(mine[0].key, france.key)), "those of the viewer stay above the others")
        assertNull(ListMove.ofGroups(all, setOf(OrderContainer.Favourites.encode())))
        assertNull(ListMove.ofGroups(all, mine.map { it.key }.toSet()), "there is nothing to go past")
    }

    @Test
    fun theThemesOfACountryStayUnderIt() {
        val all = listOf(CountryTheme("FR", "news"), CountryTheme("FR", "sport"), CountryTheme("BE", "news")).map(::of)
        assertEquals(all.take(2), assertNotNull(ListMove.ofGroups(all, setOf(all[1].key))).shown)
        assertNull(ListMove.ofGroups(all, setOf(all[0].key, all[2].key)))
    }

    @Test
    fun thoseApartComeTogetherWhereTheFirstWas() {
        val move = moving("abcdef", "eb")
        assertEquals("abecdf", move.keys, "in the order of the list")
        assertEquals(listOf(1, 2), (0..5).filter(move::isMoved))
        assertTrue(move.hasChanged(), "they were apart")
    }

    @Test
    fun theyGoAPlaceAtATimeAndStopAtBothEnds() {
        val move = moving("abcdef", "bc")
        assertEquals("bcadef", move.up().keys)
        assertEquals("bcadef", move.up().up().keys)
        assertEquals("adbcef", move.down().keys)
        assertEquals("bcadef", move.first().keys)
        assertEquals("adefbc", move.last().keys)
        assertEquals("adefbc", move.last().down().keys)
        assertEquals(listOf(true, false), move.first().let { listOf(it.isFirst, it.isLast) })
        assertEquals(listOf(false, true), move.last().let { listOf(it.isFirst, it.isLast) })
        assertEquals("adefbc", move.to(40).keys)
        assertEquals("bcadef", move.to(-3).keys)
    }

    @Test
    fun theGestureIsBetweenTheTwoThatStayAround() {
        val list = listOf(group("abcdef"))
        fun around(move: ListMove) = move.channels(list).let { it.after?.key to it.before?.key }
        assertEquals("d" to "e", around(moving("abcdef", "bc").down()))
        assertEquals(null to "a", around(moving("abcdef", "bc").first()))
        assertEquals("f" to null, around(moving("abcdef", "bc").last()))
        assertEquals("a" to "c", around(moving("abcdef", "be")), "never one of those moved")
        assertEquals(listOf(channel('b'), channel('e')), moving("abcdef", "eb").channels(list).channels)
    }

    @Test
    fun backWhereTheyWereIsNoChange() {
        assertFalse(moving("abcdef", "bc").hasChanged())
        assertFalse(moving("abcdef", "bc").down().up().hasChanged())
        assertTrue(moving("abcdef", "bc").down().hasChanged())
    }

    /** The list is made again meanwhile: the rows stay as they are, and the place is taken between those still there. */
    @Test
    fun aNeighbourGoneSinceLeavesItsPlaceToTheNextOne() {
        val move = moving("abcdef", "b").down().down()
        assertEquals("acdbef", move.keys)
        val now = listOf(group("xabcf"))
        assertTrue(move.isWholeIn(now))
        assertEquals("c" to "f", move.channels(now).let { it.after?.key to it.before?.key })
    }

    @Test
    fun oneOfThemGoneSinceIsNotMovedWithoutIt() {
        val move = moving("abcdef", "bc").down()
        assertFalse(move.isWholeIn(listOf(group("abdef"))))
        assertFalse(move.isWholeIn(emptyList()), "nor is any once their group is gone")
    }

    @Test
    fun oneThatIsNotInTheGroupOrAloneInItIsNotMoved() {
        assertNull(ListMove.of(group("abc"), setOf(channel('z'))))
        assertNull(ListMove.of(group("abc"), setOf(channel('a'), channel('z'))))
        assertNull(ListMove.of(group("a"), setOf(channel('a'))))
    }
}
