package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow

/** What is over the list, how Back puts it away, and what ends it. */
class HeldChannelListTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val session = LiveSession(scope, FakePlaybackEngine<Any>(), MutableStateFlow(listOf("Un")), "Un") { PlaybackItem("http://stream.invalid/live") }
    private val channels = (1..3).map { Channel("s", "$it") }
    private val group = LiveGroup(Country("FR").encode(), null, channels.map { LiveChannel(it, it.key) })
    private val ticked = ListSelection(setOf(channels[0]))

    private fun held() = HeldChannelList(ChannelListState(open = group.key, programmesOf = channels[1])).also {
        it.selection = ticked
        it.move = ListMove.of(group, ticked.channels)
    }

    @AfterTest
    fun stop() {
        session.close()
        scope.cancel()
    }

    @Test
    fun backLeavesTheFullscreenThenTheMoveThenWhatIsTickedThenTheProgrammes() {
        val list = held()
        session.touched(Touch.ENTER_FULLSCREEN)
        assertFalse(session.back(list))
        assertNotNull(list.move, "it was under the fullscreen: it is back with the screen")
        assertFalse(session.back(list))
        assertNull(list.move)
        assertEquals(ticked, list.selection, "the move given up, what was ticked still is")
        assertFalse(session.back(list))
        assertFalse(list.isArranging)
        assertNotNull(list.state.programmesOf)
        assertFalse(session.back(list))
        assertTrue(session.back(list))
    }

    /** As the TV: two items ticked are not lost to one Back too many. */
    @Test
    fun backAsksBeforeItGivesUpSeveralAndNotOneAlone() {
        val list = held().also { it.move = null; it.leaving.count = 2 }
        assertFalse(session.back(list))
        assertTrue(list.leaving.isAsked)
        assertEquals(ticked, list.selection)
        list.leaving.stay()
        list.leaving.count = 1
        assertFalse(session.back(list))
        assertNull(list.selection)
        assertFalse(list.leaving.isAsked)
        list.showsHidden = true
        list.hiddenTicks.value = emptySet()
        list.leavingHidden.count = 2
        assertFalse(session.back(list))
        assertTrue(list.leavingHidden.isAsked)
        assertNotNull(list.hiddenTicks.value)
    }

    @Test
    fun theAppLeftNothingIsTickedAnyMore() {
        val list = held().also { it.showsHidden = true; it.hiddenTicks.value = setOf(channels[0]) }
        list.endArranging()
        assertFalse(list.isArranging)
        assertNull(list.hiddenTicks.value)
    }

    private fun told(gesture: OrganizeGesture<Channel>, end: GestureEnd) = ListEdits.Told(gesture, end, Named())

    @Test
    fun whatWasAskedForEndsTheModeOnceDoneAndNotIfItFailed() {
        val gesture = OrganizeGesture.HideAll(ticked.channels, emptySet())
        val list = held().also { it.asked = gesture }
        list.onTold(told(gesture, GestureEnd.Failed))
        assertEquals(ticked, list.selection)
        list.asked = gesture
        list.onTold(told(gesture, GestureEnd.Done))
        assertFalse(list.isArranging)
    }

    @Test
    fun whatAnotherChangeCameToLeavesTheModeOpen() {
        val list = held()
        list.onTold(told(OrganizeGesture.HideAll(ticked.channels, emptySet()), GestureEnd.Done))
        assertTrue(list.isArranging, "told before these were ticked")
        list.asked = OrganizeGesture.RemoveFavourites(ticked.channels)
        list.onTold(told(OrganizeGesture.HideAll(ticked.channels, emptySet()), GestureEnd.Done))
        assertTrue(list.isArranging)
    }

    @Test
    fun aGroupMadeOfThemEndsItOnceNamed() {
        val asked = OrganizeGesture.NewGroupOf(ticked.channels)
        val list = held().also { it.asked = asked }
        list.onTold(told(Given(asked, "Mine"), GestureEnd.GroupMade("g")))
        assertFalse(list.isArranging)
    }

    /** The whole screen gives them back where they were; those of another channel are shown from today. */
    @Test
    fun thePlaceInTheProgrammesIsThatOfTheirChannel() {
        val list = held()
        val place = list.programmes
        list.state = list.state.toggled("other")
        assertSame(place, list.programmes)
        list.state = list.state.programmesFor(channels[2])
        assertNotSame(place, list.programmes)
        val other = list.programmes
        list.state = list.state.programmesFor(null)
        list.state = list.state.programmesFor(channels[2])
        assertNotSame(other, list.programmes, "asked for again")
    }
}
