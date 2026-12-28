package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.hasStarted
import io.github.zimbrel.qorvel.tv.live.holdFor
import io.github.zimbrel.qorvel.ui.movies.MovieHolder
import io.github.zimbrel.qorvel.ui.movies.MovieScreenState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** Runs [hold] while the first picture of a channel or of a movie is awaited, until the caller is cancelled. A channel that is paused awaits none. */
internal suspend fun whileOpening(live: LiveHolder<*>, movie: MovieHolder<*>, hold: suspend () -> Unit): Unit = coroutineScope {
    launch { holdFor(live.openings(), hold) }
    launch { holdFor(movie.openings(), hold) }
}

/** The channel that opens, and null once it is there. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun LiveHolder<*>.openings(): Flow<Any?> = opened.flatMapLatest { session ->
    val engine = engine
    if (session == null || engine == null) return@flatMapLatest flowOf(null)
    combine(session.playback, session.state, engine.hasStarted()) { playback, state, hasStarted ->
        when (playback) {
            LivePlayback.Loading, LivePlayback.Reconnecting -> state.channel
            LivePlayback.Playing -> state.channel.takeIf { !hasStarted && !state.paused }
            LivePlayback.Held, LivePlayback.Refreshing, is LivePlayback.Failed, is LivePlayback.Blocked -> null
        }
    }
}

/** The same for a movie. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun MovieHolder<*>.openings(): Flow<Any?> = opened.flatMapLatest { session ->
    val engine = engine
    if (session == null || engine == null) return@flatMapLatest flowOf(null)
    combine(session.state, engine.hasStarted()) { state, hasStarted ->
        session.takeIf { state == MovieScreenState.OPENING || state == MovieScreenState.RECONNECTING || state == MovieScreenState.PLAYING && !hasStarted }
    }
}
