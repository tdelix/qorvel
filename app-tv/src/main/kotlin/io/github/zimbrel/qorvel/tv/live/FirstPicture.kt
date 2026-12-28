package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether what plays is there to see, or has nothing to be seen, as a radio. */
internal fun PlaybackEngine<*>.hasStarted(): Flow<Boolean> =
    combine(videoSize, streamInfo) { picture, stream -> picture != null || stream?.hasPicture == false }.distinctUntilChanged()

/** Runs [hold] for each of [opened], what opens and has no picture yet, until it has one or no longer opens: null then. */
internal suspend fun <T : Any> holdFor(opened: Flow<T?>, hold: suspend () -> Unit) = opened.distinctUntilChanged().collectLatest { if (it != null) hold() }
