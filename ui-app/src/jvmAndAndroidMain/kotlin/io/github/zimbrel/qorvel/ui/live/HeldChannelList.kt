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

    /** Whether the group of the channel that plays was opened by itself, which is done once. */
    internal var isOpenedForCurrent = false

    internal val scroll = LazyListState()
}

/**
 * The system's Back on the live screen: out of the fullscreen first, then the hidden items, or the programmes of a channel, are put away in [list], and only then is
 * the screen left, which true says.
 */
fun LiveSession<*>.back(list: HeldChannelList): Boolean {
    if (!touch.value.fullscreen && list.showsHidden) {
        list.showsHidden = false
        return false
    }
    if (!touch.value.fullscreen && list.state.programmesOf != null) {
        list.state = list.state.programmesFor(null)
        return false
    }
    return touched(Touch.BACK)
}
