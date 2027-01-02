package io.github.zimbrel.qorvel.tv.work

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Leaves the connections to the guides a channel waits for: the other lists and guides ask for nothing meanwhile, and those neither once it is over.
 *
 * @param toPlay how many screens play, or will once the wait is over. With none, the app has opened on a list: the guide that downloads is in nobody's way,
 * and goes on.
 */
internal class AwaitedGuides(private val toPlay: StateFlow<Int>) {
    private class Turn(val ids: Set<String>, val isOver: Boolean = false)

    private val turn = MutableStateFlow<Turn?>(null)
    private val running = MutableStateFlow(0)

    /** Whether a channel waits. */
    val isAwaited: Flow<Boolean> = turn.map { it != null }.distinctUntilChanged()

    /** Whether a channel waits for [id]. */
    fun hasTurn(id: String): Boolean = turn.value?.let { id in it.ids && !it.isOver } == true

    /** Returns once no channel waits. */
    suspend fun over() {
        turn.first { it == null }
    }

    /** The guides [ids] are waited for as long as [wait] runs. It returns once what still downloads let go of its connection, or takes too long to. */
    suspend fun during(ids: Set<String>, wait: suspend () -> Unit) {
        turn.value = Turn(ids)
        try {
            wait()
        } finally {
            turn.value = Turn(ids, isOver = true)
            withContext(NonCancellable) { awaitIdle(orNoneToPlay = true) }
            turn.value = null
        }
    }

    /** Whether [id] is not to download, or no longer, with [toPlay] screens that wait for the end of it. */
    private fun Turn?.stops(id: String, toPlay: Int): Boolean = this != null && (id !in ids || (isOver && toPlay > 0))

    private suspend fun awaitIdle(orNoneToPlay: Boolean = false) {
        withTimeoutOrNull(PlaybackPriority.LONGEST_YIELD) { combine(running, toPlay) { running, toPlay -> running == 0 || (orNoneToPlay && toPlay == 0) }.first { it } }
    }

    /**
     * Runs [ask], the download of the list or of the guide [id], stopped while a channel waits for another one, and once a channel has waited enough for
     * this one: false then. One that a channel waits for is asked for once the others let go of their connections, or take too long to. A failure of its own goes to the caller.
     */
    suspend fun run(id: String, ask: suspend () -> Unit): Boolean {
        if (hasTurn(id)) awaitIdle()
        var gaveWay = false
        running.update { it + 1 }
        try {
            // Not left to what watches: it may see it a moment after the provider was asked.
            if (turn.value.stops(id, toPlay.value)) return false
            coroutineScope {
                val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                    combine(turn, toPlay) { turn, toPlay -> turn.stops(id, toPlay) }.first { it }
                    gaveWay = true
                    this@coroutineScope.cancel()
                }
                ask()
                watch.cancel()
            }
        } catch (e: Exception) {
            // The caller's own cancel goes on, whatever happened to the download.
            currentCoroutineContext().ensureActive()
            // A connection cut halfway may fail as a network that breaks: it gave way all the same.
            if (!gaveWay) throw e
            return false
        } finally {
            running.update { it - 1 }
        }
        return true
    }
}
