package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps the connections to the providers for what the viewer watches: a screen that plays says so by
 * [playing], a scheduled refresh runs in [unlessPlaying]. The same rule whatever the connections a provider allows.
 *
 * @param closed waits until no stream is open, the player stopping its own without waiting, and fails with a [StreamGate.StillOpenException]
 * rather than let a refresh run beside one.
 */
class PlaybackPriority(
    private val closed: suspend () -> Unit = {},
    private val unknownStreams: StateFlow<Boolean> = MutableStateFlow(false),
) {
    private val screens = MutableStateFlow(0)
    private val openings = MutableStateFlow(0)
    private val waits = MutableStateFlow(0)
    private val refreshes = MutableStateFlow(0)
    private val stillOpen = MutableStateFlow(false)

    /** Whether something plays, or is about to. */
    val isPlaying: Boolean get() = screens.value > 0

    /** The same, as it changes. */
    val plays: Flow<Boolean> = screens.map { it > 0 }.distinctUntilChanged()

    /** What the exchanges with the storage give way to: an [opening] before what already plays, and nothing while a screen is [awaitingNews]. */
    val viewing: Flow<Viewing> = combine(screens, openings, waits) { screens, openings, waits ->
        if (openings > 0) Viewing.OPENING else if (screens > 0 && waits == 0) Viewing.PLAYING else Viewing.NOTHING
    }.distinctUntilChanged()

    /** Whether the last refresh that waited for a stream found it open still, nothing having played since. */
    val isStillOpen: StateFlow<Boolean> = stillOpen.asStateFlow()

    /**
     * Waits, when a stream was found open that nobody will tell closed, for the next playback or for that connection to be known closed (its
     * stop came back): it refuses at once, and what tries again before would spin without asking anything of a provider. Returns at once when
     * no connection is unknown. For what loops until its refresh ran.
     */
    suspend fun awaitNextPlayIfStreamStuck() {
        combine(plays, unknownStreams) { isPlaying, isUnknown -> isPlaying || !isUnknown }.first { it }
    }

    /** Something plays, or is about to, until the caller is cancelled. */
    suspend fun playing(): Nothing {
        screens.update { it + 1 }
        stillOpen.value = false
        try {
            awaitCancellation()
        } finally {
            screens.update { it - 1 }
        }
    }

    /**
     * The screen that says [playing] has nothing open, and waits for what the other devices tell, or for what the viewer answers to it, until the caller is
     * cancelled: the refreshes stay away as for what plays, and what is exchanged goes to its end, however long.
     */
    suspend fun awaitingNews(): Nothing {
        waits.update { it + 1 }
        try {
            awaitCancellation()
        } finally {
            waits.update { it - 1 }
        }
    }

    /** The first picture is awaited, until the caller is cancelled or [LONGEST_OPENING] is over: a stream that never says that it started blocks nothing. */
    suspend fun opening() {
        openings.update { it + 1 }
        try {
            delay(LONGEST_OPENING)
        } finally {
            openings.update { it - 1 }
        }
    }

    /** Waits until nothing is [opening]. */
    suspend fun awaitOpened() {
        openings.first { it == 0 }
    }

    /**
     * Runs [refresh] once the last stream is closed, stopped as soon as something plays and not started when something does, nor beside a
     * stream that stays open: false then, once it has cleaned up. A refresh that fails otherwise throws at the caller. One that
     * [asksNothing] of a provider does not wait for the stream. [onStillOpen] is told that it is the stream that kept it from starting.
     */
    suspend fun unlessPlaying(asksNothing: Boolean = false, onStillOpen: () -> Unit = {}, refresh: suspend () -> Unit): Boolean {
        var gaveWay = false
        // Before the wait for the stream: a channel that waits for the same one would open beside a refresh that starts then.
        refreshes.update { it + 1 }
        try {
            coroutineScope {
                val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                    screens.first { it > 0 }
                    gaveWay = true
                    this@coroutineScope.cancel()
                }
                ensureActive()
                try {
                    if (!asksNothing) {
                        closed()
                        stillOpen.value = false
                    }
                } catch (e: StreamGate.StillOpenException) {
                    gaveWay = true
                    stillOpen.value = true
                    onStillOpen()
                    throw e
                }
                refresh()
                watch.cancel()
            }
        } catch (e: Exception) {
            // The caller's own cancel goes on, whatever happened to the refresh.
            currentCoroutineContext().ensureActive()
            // A connection cut halfway may fail as a network that breaks: it gave way all the same.
            if (!gaveWay) throw e
            return false
        } finally {
            refreshes.update { it - 1 }
        }
        return true
    }

    /** Waits for the refreshes under way to let go of their connections, no longer than [LONGEST_YIELD]. */
    suspend fun awaitYield() {
        withTimeoutOrNull(LONGEST_YIELD) { refreshes.first { it == 0 } }
    }

    companion object {
        /** A list being put in place goes to its end, which may be long on an old box: it downloads nothing any more. */
        val LONGEST_YIELD = 2.seconds

        /** Slower than any channel that opens, on an old box and through a portal. */
        val LONGEST_OPENING = 30.seconds
    }
}
