package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is ticked, and what can be done to all of it at once. */
class ListSelectionTest {
    private fun channel(key: Int) = Channel("s", "$key")
    private fun group(container: OrderContainer, vararg keys: Int, name: String? = null) = LiveGroup(container.encode(), name, keys.map { LiveChannel(channel(it), "Channel $it") })
    private fun ticked(vararg keys: Int) = ListSelection(keys.map(::channel).toSet())

    private val favourites = group(OrderContainer.Favourites, 3)
    private val recent = group(OrderContainer.Recent, 1, 2)
    private val mine = group(PersonalGroup("p"), 1, 2, name = "Mine")
    private val france = group(Country("FR"), 1, 2, 3, 4)
    private val belgium = group(Country("BE"), 5, 6)
    private val groups = listOf(favourites, recent, mine, france, belgium)

    @Test
    fun aTouchTicksThenUnticks() {
        assertEquals(ticked(1, 2), ticked(1).toggled(channel(2)))
        assertEquals(ticked(2), ticked(1, 2).toggled(channel(1)))
    }

    @Test
    fun aRowOfThemIsTickedFromTheLastOneWhicheverComesFirst() {
        assertEquals(ticked(5, 2, 3, 4), ticked(5, 2).extended(channel(2), channel(4), france))
        assertEquals(ticked(1, 2, 3), ticked(3).extended(channel(3), channel(1), france))
        assertEquals(ticked(5, 1), ticked(5).extended(channel(5), channel(1), france), "from another group, that one alone")
        assertEquals(ticked(1), ticked().extended(null, channel(1), france))
    }

    @Test
    fun aWholeGroupIsTickedThenUntickedAndTheRestStays() {
        val all = ticked(1, 5).allToggled(france)
        assertEquals(ticked(1, 2, 3, 4, 5), all)
        assertTrue(all.hasAllOf(france))
        assertEquals(ticked(5), all.allToggled(france))
        assertFalse(ticked().hasAllOf(group(PersonalGroup("empty"))), "an empty group has nothing ticked")
    }

    /** The list is made again while channels are ticked: one that left it is not counted, and nothing is asked for it. */
    @Test
    fun aChannelThatLeftTheListIsNoLongerCountedAndCountsAgainOnceBack() {
        val selection = ticked(4, 9, 1)
        assertEquals(listOf("Channel 1", "Channel 4"), selection.presentIn(listOf(france)).map { it.name }, "in the order of the list, not of the touches")
        assertEquals(2, selection.presentIn(groups).size, "each once, in however many groups")
        assertEquals(3, selection.presentIn(groups + group(Country("DE"), 9)).size)
    }

    private fun offered(selection: ListSelection, open: LiveGroup?) = selection.actions(groups, open?.key)

    @Test
    fun nothingTickedOffersNothing() {
        assertEquals(emptySet(), offered(ticked(), france))
        assertEquals(emptySet(), offered(ticked(9), france), "nor what is gone")
    }

    @Test
    fun aMoveIsOfOneGroupWhoseOrderIsTheViewers() {
        assertTrue(SelectionAction.MOVE in offered(ticked(1, 2), france))
        assertTrue(SelectionAction.MOVE in offered(ticked(1), mine))
        assertFalse(SelectionAction.MOVE in offered(ticked(1, 5), france), "one is in another group")
        assertFalse(SelectionAction.MOVE in offered(ticked(1), recent), "those watched last are in the order of the time")
        assertFalse(SelectionAction.MOVE in offered(ticked(1), null), "no group is open")
        assertFalse(SelectionAction.MOVE in offered(ticked(1, 2, 3, 4), france), "there is nothing to go past")
    }

    @Test
    fun theFavouritesAreJoinedWhileOneIsMissingAndLeftOnceAllAreThere() {
        val both = listOf(SelectionAction.ADD_FAVOURITES, SelectionAction.REMOVE_FAVOURITES)
        assertEquals(listOf(true, false), both.map { it in offered(ticked(1, 3), france) })
        assertEquals(listOf(false, true), both.map { it in offered(ticked(3), france) })
    }

    @Test
    fun onlyAGroupOfTheViewerIsLeft() {
        assertTrue(SelectionAction.REMOVE_FROM_GROUP in offered(ticked(1, 2), mine))
        assertFalse(SelectionAction.REMOVE_FROM_GROUP in offered(ticked(1, 3), mine), "one is not in it")
        assertFalse(SelectionAction.REMOVE_FROM_GROUP in offered(ticked(1, 2), france))
    }

    @Test
    fun eachActionIsOneGestureOnAllThatIsTicked() {
        fun gesture(action: SelectionAction, selection: ListSelection, open: LiveGroup = france) = selection.gesture(action, groups, open.key)
        assertEquals(OrganizeGesture.HideAll(setOf(channel(1), channel(5)), emptySet()), gesture(SelectionAction.HIDE, ticked(5, 1, 9)))
        assertEquals(OrganizeGesture.AddFavourites(listOf(channel(1), channel(4))), gesture(SelectionAction.ADD_FAVOURITES, ticked(4, 3, 1)), "those missing, after the last one")
        assertEquals(OrganizeGesture.RemoveFavourites(setOf(channel(3))), gesture(SelectionAction.REMOVE_FAVOURITES, ticked(3)))
        assertEquals(OrganizeGesture.RemoveAllFromGroup(mine.key, setOf(channel(1))), gesture(SelectionAction.REMOVE_FROM_GROUP, ticked(1), mine))
        assertNull(gesture(SelectionAction.MOVE, ticked(1)), "the viewer says where to first")
        assertNull(gesture(SelectionAction.HIDE, ticked(9)))
    }

    @Test
    fun aGroupIsOfferedForThoseItLacks() {
        val empty = group(PersonalGroup("q"), name = "Empty")
        val all = groups + empty
        assertEquals(listOf(empty), ticked(1, 2).groupsToJoin(all))
        assertEquals(listOf(mine, empty), ticked(1, 5).groupsToJoin(all))
        assertEquals(OrganizeGesture.AddAllToGroup(mine.key, setOf(channel(5))), ticked(1, 5).joining(mine, all))
        assertEquals(listOf(channel(1), channel(5)), ticked(5, 1).newGroup(all).channels.toList(), "in the order of the list")
    }
}
