package io.github.zimbrel.qorvel.tv.live

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Tells [add] for how long the channel of [wanted] played, live or not, as it plays: from [WATCHED_FROM] on, a channel only passed by a
 * zap being no channel watched, then every [TOLD_EVERY], for an app killed to lose little, and as it stops. A pause, a wait and a
 * failure do not count. A reconnection, a refresh and the loading of another quality, chosen or not, do not either, but the channel is the same one after them: it counts again at once.
 * [begin] is told each time a channel starts to count, before it is added.
 *
 * @param counted the one channel that may count, null as long as it is not known to: it is waited for as a reconnection is. Null where any counts.
 */
class WatchRecorder<C : Any>(
    private val wanted: StateFlow<LiveState<C>>,
    private val playback: Flow<LivePlayback>,
    private val time: TimeSource = TimeSource.Monotonic,
    private val counted: Flow<C?>? = null,
    private val begin: (channel: C) -> Unit = {},
    private val add: (channel: C, time: Duration) -> Unit,
) {
    /** Runs until cancelled. */
    suspend fun run() {
        // The channel that counts already, as long as it only reconnects.
        var counting: C? = null
        // What a refresh stopped loads again before it plays.
        var isRefreshed = false
        val quality = Quality<C>()
        combine(wanted, playback, counted?.map { Counted<C>(it) } ?: flowOf(null)) { state, plays, only ->
            isRefreshed = plays == LivePlayback.Refreshing || (isRefreshed && plays == LivePlayback.Loading)
            val isAnother = quality.isAnother(state, plays)
            when {
                state.paused -> null
                plays == LivePlayback.Playing -> Seen(state.channel, plays = only == null || only.channel == state.channel)
                plays == LivePlayback.Reconnecting || isRefreshed || (isAnother && plays == LivePlayback.Loading) -> Seen(state.channel, plays = false)
                else -> null
            }
        }.distinctUntilChanged().collectLatest { seen ->
            if (seen?.channel != counting) counting = null
            if (seen?.plays == true) record(seen.channel, goesOn = seen.channel == counting) { counting = seen.channel }
        }
    }

    /** Tells the loading of another quality of the line, or of the channel in its place, from that of a line asked for. */
    private class Quality<C : Any> {
        private var former: LiveState<C>? = null
        private var isAnother = false
        private var hasLoaded = false

        /** Whether what [plays] of [state] is another quality than what played before it, and did not play yet. */
        fun isAnother(state: LiveState<C>, plays: LivePlayback): Boolean {
            val before = former
            former = state
            if (before == null || before.channel != state.channel || before.replay != null || state.replay != null) {
                isAnother = false
            } else if (before.variant != state.variant) {
                isAnother = true
                hasLoaded = false
            }
            when (plays) {
                LivePlayback.Loading, LivePlayback.Reconnecting -> hasLoaded = true
                // The one before may still be said to play.
                LivePlayback.Playing -> if (hasLoaded) isAnother = false
                LivePlayback.Refreshing -> Unit
                else -> isAnother = false
            }
            return isAnother
        }
    }

    private data class Seen<C>(val channel: C, val plays: Boolean)

    private class Counted<C>(val channel: C?)

    private suspend fun record(channel: C, goesOn: Boolean, onCounted: () -> Unit): Nothing {
        val start = time.markNow()
        var told = Duration.ZERO
        fun tell() {
            val played = start.elapsedNow()
            if (played > told) add(channel, played - told)
            told = played
        }
        if (!goesOn) {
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
