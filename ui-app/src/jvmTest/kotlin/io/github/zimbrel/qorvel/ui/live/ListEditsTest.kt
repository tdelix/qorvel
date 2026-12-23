package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** The changes of the list one after the other: what they lack, what is told of them, and how the last one is taken back. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListEditsTest {
    private val alpha = Channel("s", "1")
    private val hide = OrganizeGesture.HideChannel(alpha)
    private val written = mutableListOf<OrganizeGesture<Channel>>()
    private var end: (OrganizeGesture<Channel>) -> CompletableDeferred<GestureEnd> = { CompletableDeferred(GestureEnd.Done) }

    private fun TestScope.edits() = ListEdits(backgroundScope) { written += it; end(it) }

    @Test
    fun whatHidesIsTakenBackForEightSecondsNotAfter() = runTest {
        val edits = edits()
        edits.make(hide, listOf("Alpha"))
        runCurrent()
        assertEquals(true to listOf("Alpha"), edits.told.value?.let { it.offersUndo to it.names })
        advanceTimeBy(7.seconds)
        edits.undo()
        runCurrent()
        assertEquals(listOf(hide, OrganizeGesture.Undo(hide)), written.toList())
        assertEquals(false, edits.told.value?.offersUndo, "it is told, and not taken back in turn")
        edits.make(hide)
        runCurrent()
        advanceTimeBy(8.seconds)
        runCurrent()
        assertNull(edits.told.value)
        edits.undo()
        assertEquals(3, written.size)
    }

    @Test
    fun whatFailedIsToldAndNotTakenBack() = runTest {
        end = { CompletableDeferred(GestureEnd.Failed) }
        val edits = edits()
        edits.make(hide)
        runCurrent()
        assertEquals(GestureEnd.Failed to false, edits.told.value?.let { it.end to it.offersUndo })
    }

    @Test
    fun theLastOneAloneIsTaken() = runTest {
        val first = CompletableDeferred<GestureEnd>()
        val favourite = OrganizeGesture.AddFavourite(alpha)
        end = { if (it == hide) first else CompletableDeferred(GestureEnd.Done) }
        val edits = edits()
        edits.make(hide)
        edits.make(favourite)
        runCurrent()
        first.complete(GestureEnd.Done)
        runCurrent()
        assertEquals(favourite, edits.told.value?.gesture)
        edits.undo()
        assertEquals(2, written.size, "the button of a favourite takes it back, not this")
    }

    @Test
    fun aNameIsAskedForFirstAndNothingIsWrittenWithoutIt() = runTest {
        val edits = edits()
        val rename = OrganizeGesture.RenameChannel(alpha)
        edits.make(rename)
        runCurrent()
        assertEquals(rename, edits.toName.value)
        edits.cancel()
        edits.name("Late")
        assertEquals(emptyList(), written.toList())
        edits.make(rename)
        edits.name("Mine")
        runCurrent()
        assertEquals(listOf<OrganizeGesture<Channel>>(Given(rename, "Mine")), written.toList())
        assertNull(edits.toName.value)
    }

    @Test
    fun whatAsksForThePinWaitsForItAndIsForgottenOnceTheAppIsLeft() = runTest {
        end = { CompletableDeferred(GestureEnd.Locked) }
        val edits = edits()
        val show = OrganizeGesture.Show(alpha)
        edits.make(show)
        runCurrent()
        assertEquals(show, edits.toUnlock.value)
        assertNull(edits.told.value, "nothing was changed, and nothing failed")
        edits.leave()
        assertNull(edits.toUnlock.value)
    }

    @Test
    fun leavingTheAppTakesTheWayBackAway() = runTest {
        val edits = edits()
        edits.make(hide)
        runCurrent()
        edits.leave()
        edits.undo()
        assertEquals(1, written.size)
        assertNull(edits.told.value)
    }

    @Test
    fun eachEntryOfTheMenuIsItsGesture() {
        val line = LiveChannel(alpha, "Alpha", place = CountryTheme("FR", "sport"))
        val mine = LiveGroup(PersonalGroup("p").encode(), "Mine", emptyList())
        val france = LiveGroup(Country("FR").encode(), null, listOf(line))
        val ofChannel = ItemMenu(france, line)
        assertEquals(OrganizeGesture.AddToGroup(mine.key, alpha), ofChannel.gesture(AddToGroup(mine)))
        assertEquals(OrganizeGesture.NewGroup(alpha), ofChannel.gesture(ItemAction.NEW_GROUP))
        assertEquals(OrganizeGesture.RenameChannel(alpha), ofChannel.gesture(ItemAction.RENAME))
        assertEquals(OrganizeGesture.HideCountry("FR"), ofChannel.gesture(ItemAction.HIDE_GROUP), "the same item from its group and from a channel")
        assertEquals(OrganizeGesture.HideTheme("sport"), ofChannel.gesture(ItemAction.HIDE_THEME))
        assertNull(ofChannel.gesture(ItemAction.HIDDEN_ITEMS))
        val ofGroup = ItemMenu(mine)
        assertEquals(OrganizeGesture.NewGroup(null), ofGroup.gesture(ItemAction.NEW_GROUP))
        assertEquals(OrganizeGesture.RenameGroup(mine.key), ofGroup.gesture(ItemAction.RENAME))
        assertEquals(OrganizeGesture.DeleteGroup(mine.key), ofGroup.gesture(ItemAction.DELETE_GROUP))
        assertNull(ofGroup.gesture(ItemAction.HIDE_CHANNEL))
        val provided = LiveGroup(ProviderGroup("s", "News").encode(), "News", listOf(line))
        assertEquals(OrganizeGesture.HideAll(emptySet<Channel>(), setOf(provided.key)), ItemMenu(provided).gesture(ItemAction.HIDE_GROUP))
    }
}
