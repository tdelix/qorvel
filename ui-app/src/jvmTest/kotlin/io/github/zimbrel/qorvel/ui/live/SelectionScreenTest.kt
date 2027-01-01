package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.rules.TestRule

/** Channels ticked and moved by a finger, on a phone of 360 by 640. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class SelectionScreenTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val key = Country("FR").encode()
    private fun channel(at: Int) = Channel("s", "$at")
    private fun group(rows: Iterable<Int>) = LiveGroup(key, null, rows.map { LiveChannel(channel(it), "Channel $it", it) })
    private val groups = MutableStateFlow<List<LiveGroup>?>(listOf(group(0..29)))
    private val source = ChannelListSource({ groups }, { flowOf(null) }, { flowOf(emptyList()) })
    private val written = mutableListOf<OrganizeGesture<Channel>>()
    private var end: GestureEnd = GestureEnd.Done
    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { written += it; CompletableDeferred(end) })
    private val held = HeldChannelList(ChannelListState(open = key))
    private val watched = mutableListOf<Channel>()
    private var size by mutableStateOf(IntSize(360, 640))
    private var nanos = 0L
    private val scene by lazy {
        ImageComposeScene(740, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { ChannelListScreen(source, null, { watched += it }, { _, _ -> }, editing, Modifier.size(size.width.dp, size.height.dp), held) }
        }
    }

    @AfterTest
    fun stop() {
        scene.close()
        scope.cancel()
    }

    private fun frames(count: Int) = repeat(count) { Thread.sleep(10); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }

    private fun event(type: PointerEventType, x: Float, y: Float) {
        scene.sendPointerEvent(type, Offset(x, y), timeMillis = nanos / 1_000_000, type = PointerType.Touch)
        frames(2)
    }

    private fun touch(x: Float, y: Float) {
        event(PointerEventType.Press, x, y)
        event(PointerEventType.Release, x, y)
        frames(5)
    }

    /** The middle of a line of the selection: after the bar of 56, the group of 52 and the line that ticks all, of 52 too. */
    private fun line(row: Int) = 160f + 56 * row + 28

    /** The middle of a line of the move, after the bar. */
    private fun moving(row: Int) = 56f + 52 * row + 26

    private fun button(at: Int) = touch(45f + 90 * at, 610f)

    private fun select(vararg rows: Int) {
        held.selection = ListSelection(rows.map(::channel).toSet())
        frames(30)
    }

    private fun move(vararg rows: Int) {
        select(*rows)
        held.move = ListMove.of(groups.value!!.single(), rows.map(::channel).toSet())
        frames(10)
    }

    private val shown get() = assertNotNull(held.move).shown.map { (it as LiveChannel).channel.key.toInt() }

    @Test
    fun aTouchTicksAChannelAndNeverPlaysIt() {
        select(0)
        touch(100f, line(2))
        assertEquals(setOf(channel(0), channel(2)), held.selection?.channels)
        touch(100f, line(0))
        assertEquals(setOf(channel(2)), held.selection?.channels)
        touch(100f, 134f)
        assertEquals(30, held.selection?.channels?.size, "all of the group")
        assertEquals(emptyList(), watched)
        touch(28f, 28f)
        assertTrue(held.leaving.isAsked, "several are not given up at once")
        assertEquals(30, held.selection?.channels?.size)
        held.leaving.stay()
        select(0)
        touch(28f, 28f)
        assertNull(held.selection)
    }

    /** The box at the start of the line of a group ticks it; the rest of the line opens it still. */
    @Test
    fun theBoxOfAGroupTicksTheGroupItselfAndItsLineOpensIt() {
        val belgium = LiveGroup(Country("BE").encode(), null, listOf(LiveChannel(channel(90), "Channel 90")))
        groups.value = listOf(group(0..1), belgium)
        held.selection = ListSelection(emptySet(), setOf(key))
        frames(30)
        val second = 56f + 52 + 52 + 2 * 56 + 26
        touch(24f, second)
        assertEquals(setOf(key, belgium.key), held.selection?.groups)
        assertEquals(key, held.state.open)
        touch(200f, second)
        assertEquals(setOf(key, belgium.key) to belgium.key, held.selection?.groups to held.state.open)
        touch(24f, 82f)
        assertEquals(setOf(belgium.key), held.selection?.groups)
        button(0)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.HideAll(emptySet(), setOf(belgium.key))), written.toList())
        assertFalse(held.isArranging)
    }

    @Test
    fun groupsAreMovedAmongThoseTheyGoWith() {
        val others = listOf("BE", "CH").map { LiveGroup(Country(it).encode(), null, listOf(LiveChannel(channel(90), "Channel 90"))) }
        val favourites = LiveGroup(OrderContainer.Favourites.encode(), null, listOf(LiveChannel(channel(0), "Channel 0")))
        groups.value = listOf(favourites, group(0..1)) + others
        held.selection = ListSelection(emptySet(), setOf(key))
        frames(30)
        button(1)
        assertEquals(listOf(key) + others.map { it.key }, assertNotNull(held.move).shown.map { it.id })
        button(3)
        touch(320f, 28f)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.MoveGroups(listOf(key), after = others.last().key, before = null)), written.toList())
        assertFalse(held.isArranging)
    }

    @Test
    fun allThatIsTickedIsHiddenInOneChangeAndTheModeEnds() {
        select(1, 3)
        button(0)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.HideAll(setOf(channel(1), channel(3)), emptySet())), written.toList())
        assertFalse(held.isArranging)
    }

    @Test
    fun whatFailedIsTickedStill() {
        end = GestureEnd.Failed
        select(1, 3)
        button(0)
        assertEquals(1, written.size)
        assertEquals(setOf(channel(1), channel(3)), held.selection?.channels)
        end = GestureEnd.Done
        // Above what is told of it.
        touch(45f, 640f - 56 - 28)
        assertEquals(2, written.size)
        assertFalse(held.isArranging)
    }

    /** The list is made again while channels are ticked: they stay ticked, but the one that is gone, which nothing is asked for. */
    @Test
    fun aListMadeAgainKeepsWhatIsTicked() {
        select(1, 3)
        groups.value = listOf(group((0..29) - 3))
        frames(10)
        touch(100f, line(0))
        button(0)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.HideAll(setOf(channel(0), channel(1)), emptySet())), written.toList())
    }

    @Test
    fun theButtonsMoveWithoutTheHandleAndOneChangeIsWritten() {
        select(1, 3)
        button(1)
        assertEquals(listOf(0, 1, 3, 2), shown.take(4), "together, where the first was")
        button(2)
        assertEquals(listOf(0, 2, 1, 3, 4), shown.take(5))
        button(3)
        assertEquals(listOf(28, 29, 1, 3), shown.takeLast(4))
        button(0)
        assertEquals(listOf(1, 3, 0), shown.take(3))
        button(1)
        assertEquals(listOf(1, 3, 0), shown.take(3), "there is nothing before")
        assertEquals(emptyList(), written.toList())
        touch(320f, 28f)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.MoveChannels(key, listOf(channel(1), channel(3)), null, channel(0))), written.toList())
        assertFalse(held.isArranging)
    }

    @Test
    fun givenUpTheOrderIsAsItWasAndTheChannelsAreTickedStill() {
        select(1, 3)
        button(1)
        button(3)
        touch(28f, 28f)
        assertNull(held.move)
        assertEquals(setOf(channel(1), channel(3)), held.selection?.channels)
        assertEquals(emptyList(), written.toList())
    }

    @Test
    fun theHandleFollowsTheFinger() {
        move(0)
        event(PointerEventType.Press, 340f, moving(0))
        for (row in 1..4) event(PointerEventType.Move, 340f, moving(row))
        assertEquals(listOf(1, 2, 3, 4, 0, 5), shown.take(6))
        event(PointerEventType.Move, 340f, moving(2))
        event(PointerEventType.Release, 340f, moving(2))
        frames(5)
        assertEquals(listOf(1, 2, 0, 3), shown.take(4))
        assertEquals(emptyList(), written.toList(), "nothing before it is saved")
    }

    @Test
    fun heldAtTheEndOfWhatShowsTheListGoesOnUnderTheFinger() {
        move(0)
        event(PointerEventType.Press, 340f, moving(0))
        event(PointerEventType.Move, 340f, moving(4))
        event(PointerEventType.Move, 340f, 575f)
        frames(400)
        assertEquals(29, shown.indexOf(0))
        event(PointerEventType.Release, 340f, 575f)
    }

    @Test
    fun aFingerElsewhereScrollsAndMovesNothing() {
        move(0)
        event(PointerEventType.Press, 100f, moving(5))
        for (row in 4 downTo 1) event(PointerEventType.Move, 100f, moving(row))
        event(PointerEventType.Release, 100f, moving(1))
        assertEquals((0..29).toList(), shown)
    }

    @Test
    fun oneThatIsGoneMeanwhileIsToldAndNothingIsWritten() {
        move(1, 3)
        groups.value = listOf(group((0..29) - 3))
        frames(10)
        assertEquals(30, shown.size, "the rows do not change under the finger")
        touch(320f, 28f)
        assertEquals(emptyList(), written.toList())
        assertEquals(GestureEnd.Failed, editing.edits.told.value?.end)
        assertTrue(held.isArranging)
    }

    @Test
    fun theModesStayAsThePhoneTurns() {
        move(2)
        button(2)
        size = IntSize(740, 360)
        frames(10)
        assertEquals(3, shown.indexOf(2))
        size = IntSize(360, 640)
        frames(10)
        assertEquals(3, shown.indexOf(2))
        assertNotNull(held.selection)
    }
}
