package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import io.github.zimbrel.qorvel.ui.AppData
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

/** Whether [groups] are empty for want of any source: the guide then leads to one, as the TV does. */
@Composable
fun lacksSources(data: AppData, groups: List<LiveGroup>?): Boolean {
    val hasSources = produceState<Boolean?>(null, data) { data.sourceManager.kept.collect { value = it?.sources?.isNotEmpty() } }.value
    return hasSources == false && tvPlace(groups, hasSources = false, hasHidden = false, hidesAdults = false, isPlaying = false) == TvPlace.NO_SOURCE
}
