package io.github.zimbrel.qorvel.tv.series

import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlinx.coroutines.flow.Flow

/** What [read] tells of the episodes of a series, and whether its request is held back by a stream that stays open, which it is given a way to say. */
internal fun PlaybackPriority.toldHeldBack(read: (onStillOpen: () -> Unit) -> Flow<SeriesEpisodes.Known>): Flow<SeriesEpisodes.Known> = read {}
