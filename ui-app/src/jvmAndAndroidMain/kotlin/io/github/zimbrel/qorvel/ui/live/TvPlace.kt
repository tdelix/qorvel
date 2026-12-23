package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.ui.LiveGroup

/** What the entry of the live TV shows. */
enum class TvPlace { PREPARING, NO_SOURCE, ALL_HIDDEN, ADULTS_ALONE, CHANNELS }

/**
 * What is to show of [groups], null until they are read. Without any channel, the list is not always about to come: all of it may be hidden, the
 * way to show it again being offered then, or for adults alone. A channel that plays goes on once everything is hidden.
 */
fun tvPlace(groups: List<LiveGroup>?, hasSources: Boolean, hasHidden: Boolean, hidesAdults: Boolean, isPlaying: Boolean): TvPlace = when {
    groups == null -> TvPlace.PREPARING
    // A group the viewer made and left empty is no channel to show.
    groups.any { it.channels.isNotEmpty() } -> TvPlace.CHANNELS
    !hasSources -> TvPlace.NO_SOURCE
    hasHidden -> if (isPlaying) TvPlace.CHANNELS else TvPlace.ALL_HIDDEN
    hidesAdults -> TvPlace.ADULTS_ALONE
    else -> TvPlace.PREPARING
}
