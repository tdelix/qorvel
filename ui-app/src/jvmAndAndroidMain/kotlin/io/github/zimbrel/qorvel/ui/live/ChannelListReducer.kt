package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.model.ChannelRanking

/**
 * What the list of the channels shows: the group that is open, one at a time, the ranking of the groups, and the channel whose
 * programmes are shown, in a panel under 840 dp and beside the list beyond.
 */
data class ChannelListState<C : Any>(
    val open: String? = null,
    val ranking: ChannelRanking = ChannelRanking.COUNTRY,
    val programmesOf: C? = null,
)

/** A touch on a group opens it and closes the one that was open; the group open already closes. */
fun <C : Any> ChannelListState<C>.toggled(group: String): ChannelListState<C> = copy(open = if (open == group) null else group)

/** Another ranking shows other groups: nothing stays open, and no programmes are held for a channel that may be gone from them. */
fun <C : Any> ChannelListState<C>.ranked(ranking: ChannelRanking): ChannelListState<C> =
    if (ranking == this.ranking) this else ChannelListState(ranking = ranking)

/** The programmes of [channel] are asked for, or, with null, put away. */
fun <C : Any> ChannelListState<C>.programmesFor(channel: C?): ChannelListState<C> = copy(programmesOf = channel)

/** Back puts the programmes away first, then closes the group, and leaves the list when nothing is left to close. */
fun <C : Any> ChannelListState<C>.back(): Pair<ChannelListState<C>, Boolean> = when {
    programmesOf != null -> copy(programmesOf = null) to false
    open != null -> copy(open = null) to false
    else -> this to true
}

/** Whether the programmes of a channel take the place of a list [widthDp] wide: under 840 dp; beyond, they stand beside it. */
fun programmesOverList(widthDp: Float): Boolean = widthDp < 840f
