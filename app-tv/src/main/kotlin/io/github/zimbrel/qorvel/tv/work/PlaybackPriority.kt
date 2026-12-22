package io.github.zimbrel.qorvel.tv.work

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
 */
class PlaybackPriority {
    private val screens = MutableStateFlow(0)
    private val refreshes = MutableStateFlow(0)

    /** Whether something plays, or is about to. */
    val isPlaying: Boolean get() = screens.value > 0

    /** The same, as it changes. */
    val plays: Flow<Boolean> = screens.map { it > 0 }.distinctUntilChanged()

    /** Something plays, or is about to, until the caller is cancelled. */
    suspend fun playing(): Nothing {
        screens.update { it + 1 }
        try {
            awaitCancellation()
        } finally {
            screens.update { it - 1 }
        }
    }

    /**
     * Runs [refresh], stopped as soon as something plays and not started when something does: false then, once it has
     * cleaned up. A refresh that fails otherwise throws at the caller.
     */
    suspend fun unlessPlaying(refresh: suspend () -> Unit): Boolean {
        var gaveWay = false
        refreshes.update { it + 1 }
        try {
            coroutineScope {
                val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                    screens.first { it > 0 }
                    gaveWay = true
                    this@coroutineScope.cancel()
                }
                ensureActive()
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
    }

    /** What [ask] gives, asked for while nothing plays: it gives way to what plays, and is asked again once that is over. */
    suspend fun <T : Any> betweenPlays(ask: suspend () -> T): T {
        while (true) {
            plays.first { !it }
            var given: T? = null
            if (unlessPlaying { given = ask() }) given?.let { return it }
        }
    }
}
