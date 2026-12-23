package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.firstWithChannels
import io.github.zimbrel.qorvel.tv.channels.homeOf

/**
 * Where the live screen stands. [C] identifies a channel and is compared by equality: the list changes
 * while one plays (refresh, hidden channels), so an index would zap without a key.
 */
data class LiveState<C : Any>(
    val channel: C,
    val bannerVisible: Boolean,
    /** What the viewer asked for, or the system in his stead ([pause]), not what the engine does: [LivePlayer] passes it on. */
    val paused: Boolean,
    /**
     * The group of the list [channel] was chosen in, which the zap goes round; null when it is not known, and the zap then goes round
     * the one a number would give it. A channel may be in several groups, once in each.
     */
    val group: String? = null,
    /** What plays of the past instead of the live, until another channel or its end. */
    val replay: LiveReplay? = null,
    /**
     * The quality of the line [channel] stands for that plays live, chosen by the viewer; null for the line's own, its best. It holds
     * until another line is opened, or a replay: a quality broken today would come back at each opening.
     */
    val variant: C? = null,
    /** Whether the banner is opened in full, its texts whole; only while it shows. */
    val bannerOpen: Boolean = false,
    /** What [variant] took the place of by itself; null, or for another one, where the viewer chose it. Kept with it, for the live opened again to know what was asked for. */
    val switch: LiveSwitch<C>? = null,
)

/** The live went on by itself with [to], where the viewer had asked for [from]: each is a [LiveState.variant], null for the line's own. */
data class LiveSwitch<C : Any>(val from: C?, val to: C?)

/** The state after a key, and whether that key opens the channel list, the guide or the search, which have their own reducers. */
data class LiveStep<C : Any>(val state: LiveState<C>, val opensList: Boolean = false, val opensGuide: Boolean = false, val opensSearch: Boolean = false)

fun <C : Any> openLive(channel: C, group: String? = null): LiveState<C> = LiveState(channel, bannerVisible = true, paused = false, group)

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

/** Paused under its banner, by the viewer or by the system. */
fun <C : Any> LiveState<C>.pause(): LiveState<C> = copy(paused = true, bannerVisible = true)

/**
 * The channel next to this one in its group, or the one before, going round it, playing at once under its banner. Gone from its group,
 * the channel is zapped from [row] there, or from either end of it; its group gone, from the group a number would give it, else from
 * either end of the first group that has channels. Nothing else in the group, nothing changes. A playlist is never left for a group: with
 * nothing to play in it, nothing changes either.
 */
private fun <C : Any> LiveState<C>.zap(groups: List<ChannelGroup<C>>, forward: Boolean, row: Int?): LiveState<C> {
    val step = if (forward) 1 else -1
    val own = groups.indexOfFirst { it.key == group && it.channels.isNotEmpty() }
    if (own < 0 && groups.any { it.key == group && it.playlist }) return this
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

/**
 * The state once [channel] was asked for by its number, in [group], or that of its quality [variant]. The channel that plays shows
 * its banner and plays on; from a replay, it is its live that comes back.
 */
fun <C : Any> LiveState<C>.tuneTo(channel: C, group: String?, variant: C? = null): LiveState<C> =
    if (channel == this.channel && replay == null && variant == this.variant) copy(bannerVisible = true, bannerOpen = false, switch = null) else openLive(channel, group).copy(variant = variant)

/** The same line once [variant][LiveState.variant] may not play for it: what the viewer chose before the live went on with it by itself, the line's own otherwise. */
fun <C : Any> LiveState<C>.withoutVariant(): LiveState<C> = copy(variant = switch?.takeIf { it.to == variant }?.from, switch = null)

/** The same line, [variant] of it playing instead, null for its best, under its banner. */
fun <C : Any> LiveState<C>.withQuality(variant: C?): LiveState<C> = copy(variant = variant, bannerVisible = true, bannerOpen = false, switch = null)

/**
 * This state, asked for while [current] plays: the line already playing live keeps the quality chosen for it, rather than close its
 * stream for another one.
 */
fun <C : Any> LiveState<C>.reopenedFrom(current: LiveState<C>?): LiveState<C> =
    if (current != null && channel == current.channel && replay == null && current.replay == null) copy(variant = current.variant, switch = current.switch) else this
