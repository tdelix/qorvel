package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.overlay.Channel

/**
 * Where the viewer is in the list of the channels, held by the screen around it: the fullscreen takes the list away, and gives it back
 * as it was.
 */
class HeldChannelList(start: ChannelListState<Channel> = ChannelListState()) {
    var state by mutableStateOf(start)

    /** Whether the hidden items are shown in place of the list. */
    var showsHidden by mutableStateOf(false)

    /** Whether the viewer selects or moves lines: a phone held sideways then has the list in place of the picture. */
    var isArranged by mutableStateOf(false)

    /** Whether the group of the channel that plays was opened by itself, which is done once. */
    internal var isOpenedForCurrent = false

    internal val scroll = LazyListState()
}

/**
 * The system's Back on the live screen: out of the fullscreen first, then the hidden items, or the programmes of a channel, are put away in [list], and only then is
 * the screen left, which true says. On a phone that [isSideways], the picture always fills the window: there is no fullscreen to leave, and
 * the list counts only while its drawer is open, which closes after what it shows.
 */
fun LiveSession<*>.back(list: HeldChannelList, isSideways: Boolean = false): Boolean {
    val isListShown = if (isSideways) touch.value.list else !touch.value.fullscreen
    if (isListShown && list.showsHidden) {
        list.showsHidden = false
        return false
    }
    if (isListShown && list.state.programmesOf != null) {
        list.state = list.state.programmesFor(null)
        return false
    }
    if (isSideways && !touch.value.list) return true
    return touched(Touch.BACK)
}
