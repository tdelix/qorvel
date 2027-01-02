package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Density
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.arrows
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.rules.TestRule

/** The list of the channels by the keys and the mouse, 30 channels in a window of 800 by 740. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ListKeysTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val key = Country("FR").encode()
    private fun channel(at: Int) = Channel("s", "$at")
    private fun line(at: Int) = "$key/s/$at"
    private fun group(rows: Iterable<Int>) = LiveGroup(key, null, rows.map { LiveChannel(channel(it), "Channel $it", it) })
    private val groups = MutableStateFlow<List<LiveGroup>?>(listOf(group(0..29)))
    private val written = mutableListOf<OrganizeGesture<Channel>>()
    private fun editing(source: String?) = ListEditing(flowOf(emptyList()), ListEdits(scope) { written += it; CompletableDeferred(GestureEnd.Done) }, source = source)
    private val editing = MutableStateFlow(editing(null))
    private val held = HeldChannelList(ChannelListState(open = key))
    private val watched = mutableListOf<Channel>()
    private var whole = 0
    private val unheard = UnheardEscape()
    private var nanos = 0L
    private val scene by lazy {
        ImageComposeScene(800, 740, density = Density(1f), coroutineContext = loop) {
            val steps = LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher
            DisposableEffect(steps) {
                steps.addInput(unheard)
                onDispose { steps.removeInput(unheard) }
            }
            UiAppTheme {
                CompositionLocalProvider(LocalKeyAim provides KeyAim().also { it.isOn = true }) {
                    ChannelListScreen(
                        ChannelListSource({ groups }, { flowOf(null) }, { flowOf(emptyList()) }), channel(2), { watched += it }, { _, _ -> }, editing.collectAsState().value,
                        Modifier.fillMaxSize().arrows(LocalFocusManager.current), held, onWhole = { whole++ },
                    )
                }
            }
        }
    }

    @AfterTest
    fun stop() {
        scene.close()
        scope.cancel()
    }

    private fun frames(count: Int) = repeat(count) { Thread.sleep(10); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }

    private fun press(first: Key, second: Key? = null, third: Key? = null, last: Key? = null) = listOfNotNull(first, second, third, last).forEach {
        val isHeard = scene.sendKeyEvent(KeyEvent(it, KeyEventType.KeyDown))
        if (!isHeard && it == Key.Escape) unheard.goBack()
        frames(3)
        scene.sendKeyEvent(KeyEvent(it, KeyEventType.KeyUp))
        frames(5)
    }

    private fun click(x: Float, y: Float, ctrl: Boolean = false, shift: Boolean = false, isSecondary: Boolean = false) {
        val button = if (isSecondary) PointerButton.Secondary else PointerButton.Primary
        val keys = PointerKeyboardModifiers(isCtrlPressed = ctrl, isShiftPressed = shift)
        val at = Offset(x, y)
        scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = nanos / 1_000_000, keyboardModifiers = keys)
        frames(1)
        scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = nanos / 1_000_000, buttons = PointerButtons(isPrimaryPressed = !isSecondary, isSecondaryPressed = isSecondary), keyboardModifiers = keys, button = button)
        frames(3)
        scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = nanos / 1_000_000, buttons = PointerButtons(), keyboardModifiers = keys, button = button)
        frames(10)
    }

    /** The middle of a channel, after the line of the rankings and its group. */
    private fun row(at: Int) = 48f + 52 + 56 * at + 28

    private fun aimed() {
        frames(20)
        held.aimAtPlaying()
        frames(10)
    }

    @Test
    fun theArrowsGoFromLineToLineFromTheChannelThatPlays() {
        aimed()
        assertEquals(line(2), held.line)
        press(Key.DirectionDown, Key.DirectionDown)
        assertEquals(line(4), held.line)
        press(Key.DirectionUp)
        assertEquals(line(3), held.line)
        press(Key.Enter)
        assertEquals(listOf(channel(3)), watched.toList())
        assertEquals(0, whole)
    }

    @Test
    fun enterOnTheChannelThatPlaysAsksForItsPictureAlone() {
        aimed()
        press(Key.Enter)
        assertEquals(1 to 0, whole to watched.size)
    }

    @Test
    fun homeAndEndGoToBothEndsAndTheArrowsBringTheNextLinesIn() {
        aimed()
        press(Key.MoveEnd)
        assertEquals(line(29), held.line)
        press(Key.MoveHome)
        assertEquals(key, held.line)
        repeat(20) { press(Key.DirectionDown) }
        assertEquals(line(19), held.line)
    }

    @Test
    fun whatIsMovedByTheKeysIsFoundAgainAfterIt() {
        aimed()
        press(Key.Menu)
        repeat(5) { press(Key.DirectionDown) }
        press(Key.Enter)
        assertEquals(true, held.move != null)
        held.putAway()
        frames(20)
        assertEquals(line(2), held.line)
    }

    @Test
    fun hiddenByTheKeysAChannelGivesThemToTheNextOne() {
        aimed()
        press(Key.Menu)
        repeat(7) { press(Key.DirectionDown) }
        press(Key.Enter)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.HideChannel(channel(2))), written.toList())
        groups.value = listOf(group((0..29) - 2))
        frames(20)
        assertEquals(line(3), held.line)
    }

    @Test
    fun aMenuClosedGivesTheKeysBackToItsLine() {
        aimed()
        press(Key.Menu, Key.DirectionDown, Key.Escape)
        frames(20)
        press(Key.DirectionDown)
        assertEquals(line(3), held.line)
        assertEquals(emptyList(), written.toList())
    }

    @Test
    fun aClickWithCtrlTicksAndOneWithShiftTicksUpToIt() {
        frames(20)
        click(200f, row(1), ctrl = true)
        assertEquals(setOf(channel(1)), held.selection?.channels)
        // The bar of the selection is in the place of the rankings, a little higher, and a line ticks all.
        fun ticking(at: Int) = 56f + 52 + 52 + 56 * at + 28
        click(200f, ticking(4), ctrl = true)
        click(200f, ticking(6), shift = true)
        assertEquals(setOf(1, 4, 5, 6).map(::channel).toSet(), held.selection?.channels)
        assertEquals(emptyList(), watched.toList())
        held.selection = null
        frames(10)
        click(200f, row(3))
        assertEquals(listOf(channel(3)), watched.toList(), "a click alone plays, the rankings being back above")
    }

    /** Above the first group, then in its menu, on the ranking in use, and back on the line. */
    @Test
    fun theKeysChooseAnotherRanking() {
        aimed()
        press(Key.MoveEnd, Key.MoveHome, Key.DirectionUp)
        assertNull(held.line, "on the line of the rankings")
        press(Key.Enter, Key.DirectionDown, Key.Enter)
        frames(20)
        assertEquals(ListGrouping.THEME, held.state.ranking, "the one after the country")
        assertNull(held.state.open)
        press(Key.DirectionDown)
        assertEquals(key, held.line, "the keys were given back to the line")
        assertEquals(emptyList(), watched.toList())
    }

    /** Far down, and back: the line of the rankings comes with the first group. */
    @Test
    fun homeBringsTheRankingsInSight() {
        aimed()
        press(Key.MoveEnd)
        assertEquals(false, held.scroll.layoutInfo.visibleItemsInfo.any { it.index == 0 })
        press(Key.MoveHome)
        assertEquals(0 to 0, held.scroll.firstVisibleItemIndex to held.scroll.firstVisibleItemScrollOffset)
    }

    /** The line that the keys are to go to, out of sight: it comes whole, and not the one before it. */
    @Test
    fun theLineOfTheChannelThatPlaysComesWholeFromFarAway() {
        frames(20)
        held.scroll.requestScrollToItem(25)
        frames(5)
        held.aimAtPlaying()
        frames(10)
        assertEquals(line(2), held.line)
        assertEquals(line(2), held.scroll.layoutInfo.visibleItemsInfo.first().key)
    }

    @Test
    fun theMenuOpensAtThePointerAndIsWholeNearAnEdge() {
        frames(20)
        click(200f, row(0), isSecondary = true)
        // Its first entry is right under the pointer, where a sheet at the bottom has nothing.
        click(260f, row(0) + 12 + 38 + 20)
        assertEquals(channel(0), held.state.programmesOf)
        held.state = held.state.programmesFor(null)
        frames(10)
        click(780f, row(10), isSecondary = true)
        // Brought back from both edges: its last entry, the hidden items, ends where the window does.
        click(500f, 740f - 12 - 26)
        assertEquals(true, held.showsHidden)
    }

    /** As another source shows, its list may come before what changes it, or after. */
    @Test
    fun nothingIsAskedOverTheListOfAnotherSourceThanTheOneItWouldBeWrittenIn() {
        editing.value = editing("s")
        frames(20)
        click(200f, row(0), isSecondary = true)
        editing.value = editing("t")
        frames(20)
        // Where the first entry of its menu was.
        click(260f, row(0) + 12 + 38 + 20)
        assertNull(held.state.programmesOf, "the menu is gone")
        click(200f, row(3), ctrl = true)
        assertNull(held.selection)
        click(200f, row(4), isSecondary = true)
        click(260f, row(4) + 12 + 38 + 20)
        assertNull(held.state.programmesOf)
        editing.value = editing("s")
        frames(20)
        click(200f, row(3), ctrl = true)
        assertEquals(setOf(channel(3)), held.selection?.channels)
        assertEquals(emptyList(), written.toList())
    }

    /** The box is beside the line that opens the group, and each has its key. */
    @Test
    fun theKeysTickAGroupByItsBoxAndOpenItByItsLine() {
        aimed()
        press(Key.Menu)
        repeat(6) { press(Key.DirectionDown) }
        press(Key.Enter)
        frames(20)
        val ticked = ListSelection(setOf(channel(2)))
        assertEquals(ticked, held.selection)
        press(Key.MoveHome)
        assertEquals(key, held.line)
        press(Key.DirectionLeft)
        assertNull(held.line, "on the box")
        press(Key.Spacebar)
        assertEquals(setOf(key), held.selection?.groups)
        assertEquals(key, held.state.open)
        press(Key.Spacebar)
        assertEquals(emptySet(), held.selection?.groups)
        press(Key.DirectionRight)
        assertEquals(key, held.line)
        press(Key.Enter)
        assertNull(held.state.open)
        press(Key.Enter)
        assertEquals(key, held.state.open)
        assertEquals(ticked, held.selection, "nothing is ticked by it")
        assertEquals(emptyList(), watched.toList())
    }

    @Test
    fun aSecondRightClickClosesTheMenu() {
        frames(20)
        click(200f, row(0), isSecondary = true)
        click(700f, row(0), isSecondary = true)
        press(Key.DirectionDown)
        assertNull(held.state.programmesOf)
        assertEquals(emptyList(), written.toList())
    }
}

/** What a window does of an Escape that nothing in it took, and a scene alone does not: it closes the menu that is open. */
private class UnheardEscape : NavigationEventInput() {
    fun goBack() = dispatchOnBackCompleted()
}
