package io.github.zimbrel.qorvel.tv.live

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Tells [add] for how long the channel of [wanted] played, live or not, as it plays: from [WATCHED_FROM] on, a channel only passed by a
 * zap being no channel watched, then every [TOLD_EVERY], for an app killed to lose little, and as it stops. A pause, a wait and a
 * failure do not count. A reconnection and a refresh do not either, but the channel is the same one after them: it counts again at once.
 * [begin] is told each time a channel starts to count, before it is added.
 */
class WatchRecorder<C : Any>(
    private val wanted: StateFlow<LiveState<C>>,
    private val playback: StateFlow<LivePlayback>,
    private val time: TimeSource = TimeSource.Monotonic,
    private val begin: (channel: C) -> Unit = {},
    private val add: (channel: C, time: Duration) -> Unit,
) {
    /** Runs until cancelled. */
    suspend fun run() {
        // The channel that counts already, as long as it only reconnects.
        var counting: C? = null
        combine(wanted, playback) { state, plays ->
            when {
                state.paused -> null
                plays == LivePlayback.Playing -> Seen(state.channel, plays = true)
                plays == LivePlayback.Reconnecting || plays == LivePlayback.Refreshing -> Seen(state.channel, plays = false)
                else -> null
            }
        }.distinctUntilChanged().collectLatest { seen ->
            if (seen?.channel != counting) counting = null
            if (seen?.plays == true) record(seen.channel, counted = seen.channel == counting) { counting = seen.channel }
        }
    }

    private data class Seen<C>(val channel: C, val plays: Boolean)

    private suspend fun record(channel: C, counted: Boolean, onCounted: () -> Unit): Nothing {
        val start = time.markNow()
        var told = Duration.ZERO
        fun tell() {
            val played = start.elapsedNow()
            if (played > told) add(channel, played - told)
            told = played
        }
        if (!counted) {
            delay(WATCHED_FROM)
            begin(channel)
        }
        onCounted()
        try {
            while (true) {
                tell()
                delay(TOLD_EVERY)
            }
        } finally {
            tell()
        }
    }

    private companion object {
        val WATCHED_FROM = 5.seconds
        val TOLD_EVERY = 1.minutes
    }
}
