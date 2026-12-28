package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.keys.LineAim

/** A key pressed too early, by what it does. */
internal enum class EarlyKey { UP, DOWN, ENTER, MENU }

/**
 * Where the viewer is in the list of the channels, held by the screen around it: the fullscreen takes the list away, and gives it back
 * as it was.
 */
class HeldChannelList(start: ChannelListState<Channel> = ChannelListState()) {
    var state by mutableStateOf(start)

    /** Whether the hidden items are shown in place of the list. */
    var showsHidden by mutableStateOf(false)

    /** What is ticked while channels are being ticked, null the rest of the time. */
    var selection by mutableStateOf<ListSelection?>(null)

    /** The channels being moved, those ticked or one alone, null the rest of the time. */
    var move by mutableStateOf<ListMove?>(null)

    /** Whether channels are being ticked or moved: a touch on one then never plays it. */
    val isArranging: Boolean get() = selection != null || move != null

    /** What was asked for all that is ticked or moved: it stays so until that is done, and is there still if it fails. */
    internal var asked: OrganizeGesture<Channel>? = null

    /** The channel ticked last, from which the next ones are ticked in a row. */
    internal var anchor: Channel? = null

    /** Where the keys are to go in the list, null once they are there. */
    internal var aim by mutableStateOf<LineAim?>(null)

    /** The line the keys are on, null when they are elsewhere. */
    internal var line: String? = null

    /** The lines the list has now, for one that leaves it to know that it does: it goes before it is told of the others. */
    internal var lines: List<String> = emptyList()

    /** The keys go to the channel that plays, as soon as the list shows it. */
    fun aimAtPlaying() {
        early.clear()
        aim = LineAim.Playing
    }

    /** As [aimAtPlaying], unless the keys are already sent somewhere: what was pressed since is kept. */
    fun aimAgain() {
        if (aim == null) aimAtPlaying()
    }

    /** What was pressed before what it is for has the keys, in order: done once it does. */
    private val early = ArrayDeque<EarlyKey>()

    /** Whether the lines are laid out: the keys then come to the one they are sent to. */
    internal var hasLines = false

    /** Whether the keys opened a menu that does not have them yet. */
    internal var opensMenu = false

    /**
     * Keeps [event] for the line the keys are sent to, or for the menu that opens, which do not have them yet: nothing else is to act on it. False
     * when nothing is waited for, or for another key. Before the lines are there, only where nothing else has the keys, which [isAlone] says.
     */
    fun takesEarly(event: KeyEvent, isAlone: Boolean): Boolean {
        if (!opensMenu && (aim == null || !hasLines && !(isAlone && !showsHidden && move == null))) return false
        val key = when (event.key) {
            Key.DirectionUp -> EarlyKey.UP
            Key.DirectionDown -> EarlyKey.DOWN
            Key.Enter, Key.NumPadEnter -> EarlyKey.ENTER
            Key.Menu -> EarlyKey.MENU
            Key.F10 -> if (event.isShiftPressed) EarlyKey.MENU else return false
            else -> return false
        }
        if (event.type == KeyEventType.KeyDown) early += key
        return true
    }

    /** Where the arrows kept lead from [start], among [count] places. */
    internal fun afterArrows(start: Int, count: Int): Int {
        var at = start
        while (true) at = when (early.firstOrNull()) {
            EarlyKey.UP -> maxOf(at - 1, 0)
            EarlyKey.DOWN -> minOf(at + 1, count - 1)
            else -> return at
        }.also { early.removeFirst() }
    }

    /** The key kept that comes next for what has them now; the ones after are for the menu it opens, or for nothing. */
    internal fun nextEarly(): EarlyKey? = early.removeFirstOrNull().also { if (it != EarlyKey.MENU) early.clear() }

    /** The menu has the keys, or is gone. */
    internal fun menuHasKeys() {
        opensMenu = false
        early.clear()
    }

    /** Whether the group of the channel that plays was opened by itself, which is done once. */
    internal var isOpenedForCurrent = false

    internal val scroll = LazyListState()

    /** Puts away what is over the list, the last opened first; false when nothing is. The move given up, what was ticked still is. */
    fun putAway(): Boolean {
        when {
            showsHidden -> showsHidden = false
            move != null -> move = null
            selection != null -> selection = null
            else -> return false
        }
        return true
    }

    /** The app is left, or what was asked for is done: nothing is ticked nor moved any more. */
    fun endArranging() {
        move = null
        selection = null
        asked = null
    }

    /** What came of a change of the list: that of all that is ticked ends the mode, unless it failed. */
    internal fun onTold(told: ListEdits.Told) {
        val gesture = told.gesture
        if (asked == null || (gesture !== asked && (gesture as? Given<*>)?.gesture !== asked)) return
        asked = null
        if (told.isDone) endArranging()
    }
}

/**
 * The system's Back on the live screen: out of the fullscreen first, then the hidden items, the move, what is ticked, or the programmes of a channel, are put away
 * in [list], one at a time, and only then is the screen left, which true says. On a phone that [isSideways], the picture always fills the window: there is no
 * fullscreen to leave, and the list counts only while its drawer is open, which closes after what it shows, or while it has the place of the picture.
 */
fun LiveSession<*>.back(list: HeldChannelList, isSideways: Boolean = false): Boolean {
    val isListShown = if (isSideways) touch.value.list || list.isArranging else !touch.value.fullscreen
    if (isListShown && list.putAway()) return false
    if (isListShown && list.state.programmesOf != null) {
        list.state = list.state.programmesFor(null)
        return false
    }
    if (isSideways && !touch.value.list) return true
    return touched(Touch.BACK)
}
