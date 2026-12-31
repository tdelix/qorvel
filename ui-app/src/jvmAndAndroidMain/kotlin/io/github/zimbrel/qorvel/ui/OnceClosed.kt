package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlinx.coroutines.flow.Flow

/**
 * [priority], for what is asked of a provider as a stream ends: the player stops its own without waiting, and a provider counts the one
 * that is still closing. It stands in for a [PlaybackPriority] that waits by itself, as the TV's comes to, and goes once this one does.
 *
 * @param closed waits until no stream is open, and fails with a [StreamGate.StillOpenException] rather than wait for ever.
 */
class OnceClosed(private val priority: PlaybackPriority, private val closed: suspend () -> Unit) {
    /** Whether something plays, or is about to, as it changes. */
    val plays: Flow<Boolean> get() = priority.plays

    /**
     * As [PlaybackPriority.unlessPlaying], [ask] being run once the last stream is closed. Beside one that stays open nothing is asked: the
     * [StreamGate.StillOpenException] is the caller's, to be told as any failure.
     */
    suspend fun unlessPlaying(ask: suspend () -> Unit): Boolean = priority.unlessPlaying {
        // Counted among the refreshes meanwhile: a channel that waits for the same stream has this give way first.
        closed()
        ask()
    }
}
