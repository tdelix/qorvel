package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.keys.LineAim
import kotlin.time.Instant

/**
 * Where the viewer is in the list of the channels, held by the screen around it: the fullscreen takes the list away, and gives it back
 * as it was.
 */
class HeldChannelList(start: ChannelListState<Channel> = ChannelListState()) : HoldsMove {
    private var shown by mutableStateOf(start)

    var state: ChannelListState<Channel>
        get() = shown
        set(value) {
            // Those of another channel, or asked for again: from today.
            if (value.programmesOf != shown.programmesOf) programmes = HeldProgrammes()
            shown = value
        }

    /** Where the viewer is in the programmes of the channel they are shown of. */
    internal var programmes by mutableStateOf(HeldProgrammes())
        private set

    /** Whether the hidden items are shown in place of the list. */
    var showsHidden by mutableStateOf(false)

    /** What is ticked of the hidden items, null when a touch shows one again. */
    internal val hiddenTicks = mutableStateOf<Set<ListItem>?>(null)

    /** The way out of what is ticked, of the hidden items and of the list. */
    internal val leavingHidden = LeavingTicks()
    internal val leaving = LeavingTicks()

    /** What is ticked while channels are being ticked, null the rest of the time. */
    var selection by mutableStateOf<ListSelection?>(null)

    /** The channels being moved, those ticked or one alone, null the rest of the time. */
    override var move by mutableStateOf<ListMove?>(null)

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
        aim = LineAim.Playing
    }

    /** Whether the group of the channel that plays was opened by itself, which is done once. */
    internal var isOpenedForCurrent = false

    internal val scroll = LazyListState()

    /** The banner over the list, which the viewer finds as he left it too. */
    val banner = HeldBanner()

    /** Whether the list had the line of its rankings when it was last drawn. */
    internal var hadRanking = true

    /** Puts away what is over the list, the last opened first; false when nothing is. The move given up, what was ticked still is; several items ticked are given up once that is confirmed. */
    fun putAway(): Boolean {
        when {
            showsHidden && hiddenTicks.value != null -> leavingHidden.leave { hiddenTicks.value = null }
            showsHidden -> showsHidden = false
            move != null -> move = null
            selection != null -> leaving.leave { selection = null }
            else -> return false
        }
        return true
    }

    /** The app is left, or what was asked for is done: nothing is ticked nor moved any more. */
    fun endArranging() {
        move = null
        selection = null
        hiddenTicks.value = null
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

/** The day of the programmes of a channel that is shown, and the place in them: the whole screen takes them away, and gives them back. */
@Stable
internal class HeldProgrammes {
    /** What the day starts at, null for today, whatever day that becomes. */
    var day by mutableStateOf<Instant?>(null)

    val scroll = LazyListState()

    /** Whether the keys went to it once. */
    var hadKeys = false

    /** The start of the day whose programmes were put in their first place. */
    var placed: Instant? = null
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
