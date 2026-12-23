package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.ui.LiveGroup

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

    /** The group the channel that plays was last seen in, and its row there. */
    private var seen: Pair<String, Int>? = null

    /**
     * The channels the next and the previous ones of [current] are found in, round their ends: those of its group in [groups], the list in
     * the ranking shown. That group is the one open if it has the channel, else the one it was in, else, as on the TV, the first that is
     * neither the favourites nor a group of the viewer. Gone from its group, the channel keeps its row between those left; its group gone
     * too, the first group is gone round.
     */
    fun ring(groups: List<LiveGroup>, current: Channel): List<Channel> {
        val having = groups.filter { group -> group.channels.any { it.channel == current } }
        val own = having.firstOrNull { it.key == state.open } ?: having.firstOrNull { it.key == seen?.first }
            ?: having.firstOrNull { !it.isTheViewers() } ?: having.firstOrNull { it.key != RECENT }
        if (own != null) return own.channels.map { it.channel }.also { seen = own.key to it.indexOf(current) }
        val left = groups.firstOrNull { it.key == seen?.first && it.channels.isNotEmpty() }
        val row = seen?.second
        if (left == null || row == null) return groups.firstOrNull { it.key != RECENT && it.channels.isNotEmpty() }?.channels.orEmpty().map { it.channel }
        return left.channels.map { it.channel }.toMutableList().apply { add(row.coerceAtMost(size), current) }
    }

    private fun LiveGroup.isTheViewers(): Boolean =
        key == RECENT || key == OrderContainer.Favourites.encode() || OrderContainer.decode(key) is PersonalGroup

    private companion object {
        val RECENT = OrderContainer.Recent.encode()
    }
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
