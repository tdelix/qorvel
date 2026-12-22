package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.firstWithChannels
import io.github.zimbrel.qorvel.tv.channels.homeOf

/** The state after a key, and whether that key opens the channel list, the guide or the search, which have their own reducers. */
data class LiveStep<C : Any>(val state: LiveState<C>, val opensList: Boolean = false, val opensGuide: Boolean = false, val opensSearch: Boolean = false)


/**
 * The live screen's navigation.
 * [action] is what the remote mapping resolved in the live context; [groups] are those of the list in the ranking chosen, a zap going
 * round the group of the channel; [row] is the last one known of the channel there, for the zap to go on from it once the channel is
 * gone from it. [last] is the channel watched before this one, null without one, and [lastGroup] the group it played in.
 * Play/Pause pauses live. A zap and a pause show the banner,
 * which [BannerTimeout] takes away. OK goes down: to the banner, to the banner opened in full, to what acts in it, which is the screen's,
 * as the qualities a long OK lists; with nothing that acts there, OK folds it back into the banner. Back goes up: it takes the banner away,
 * opened or not, and opens the list once there is none left to hide. The arrows stay in the banner opened in
 * full, which is the screen's; any other zap closes it, and [OpenedBannerTimeout] folds it.
 */
fun <C : Any> stepLive(
    groups: List<ChannelGroup<C>>,
    state: LiveState<C>,
    action: RemoteAction,
    last: C? = null,
    lastGroup: String? = null,
    row: Int? = null,
): LiveStep<C> = when (action) {
    RemoteAction.PREVIOUS_CHANNEL -> LiveStep(state.zap(groups, forward = false, row))
    RemoteAction.NEXT_CHANNEL -> LiveStep(state.zap(groups, forward = true, row))
    RemoteAction.LAST_CHANNEL -> LiveStep(last?.let { openLive(it, lastGroup?.takeIf { key -> groups.any { group -> group.key == key && it in group.channels } }) } ?: state)
    RemoteAction.MENU -> LiveStep(state.copy(bannerVisible = true, bannerOpen = true))
    // Folded, the banner goes by itself as any other.
    RemoteAction.INFO_BANNER -> LiveStep(state.copy(bannerVisible = true, bannerOpen = state.bannerVisible && !state.bannerOpen))
    RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST -> LiveStep(state.hidden(), opensList = !state.bannerVisible)
    RemoteAction.CHANNEL_LIST -> LiveStep(state.hidden(), opensList = true)
    // There is no smaller guide over the picture: the grid stands for it.
    RemoteAction.GUIDE, RemoteAction.MINI_GUIDE -> LiveStep(state.hidden(), opensGuide = true)
    RemoteAction.SEARCH -> LiveStep(state.hidden(), opensSearch = true)
    RemoteAction.PAUSE_LIVE -> LiveStep(if (state.paused) state.copy(paused = false) else state.pause())
    else -> LiveStep(state)
}

private fun <C : Any> LiveState<C>.hidden(): LiveState<C> = copy(bannerVisible = false, bannerOpen = false)


/**
 * The channel next to this one in its group, or the one before, going round it, playing at once under its banner. Gone from its group,
 * the channel is zapped from [row] there, or from either end of it; its group gone, from the group a number would give it, else from
 * either end of the first group that has channels. Nothing else in the group, nothing changes.
 */
private fun <C : Any> LiveState<C>.zap(groups: List<ChannelGroup<C>>, forward: Boolean, row: Int?): LiveState<C> {
    val step = if (forward) 1 else -1
    val own = groups.indexOfFirst { it.key == group && it.channels.isNotEmpty() }
    val at = own.takeIf { it >= 0 } ?: groups.homeOf(channel) ?: groups.firstWithChannels()?.group ?: return this
    val channels = groups[at].channels
    val index = channels.indexOf(channel)
    val next = when {
        index >= 0 -> (index + step).mod(channels.size)
        own >= 0 && row != null -> (if (forward) row else row - 1).mod(channels.size)
        else -> if (forward) 0 else channels.lastIndex
    }
    return if (channels[next] == channel) this else openLive(channels[next], groups[at].key)
}
