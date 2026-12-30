package io.github.zimbrel.qorvel.tv.series

import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile

/**
 * What [read] tells of the episodes of a series, and whether its request is held back by a stream that stays open, which it is given a way to
 * say. No longer once another request found that stream closed, though this one still waits for its turn. It ends as the read does.
 */
internal fun PlaybackPriority.toldHeldBack(read: (onStillOpen: () -> Unit) -> Flow<SeriesEpisodes.Known>): Flow<SeriesEpisodes.Known> = flow {
    // Its own wait: a stream found open before it began may be closed since.
    val hasWaited = MutableStateFlow(false)
    val told = combine(read { hasWaited.value = true }, hasWaited, isStillOpen) { known, waited, isOpen -> if (known.isReading && waited && isOpen) known.copy(isHeldBack = true) else known }
    emitAll(told.distinctUntilChanged().transformWhile { emit(it); it.isReading })
}
