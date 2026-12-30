package io.github.zimbrel.qorvel.tv.work

import kotlin.time.Duration
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Leaves the connections to the guides a channel waits for: the other lists and guides ask for nothing meanwhile, and those neither once it is over.
 *
 * @param elapsed the time since the device started, in which it is counted how long ago a wait ended.
 */
internal class AwaitedGuides(private val elapsed: () -> Duration) {
    private class Turn(val ids: Set<String>, val isOver: Boolean = false)

    private val turn = MutableStateFlow<Turn?>(null)
    private val running = MutableStateFlow(0)

    /** The guides last waited for, and when that ended, null until then. */
    private class Former(val ids: Set<String>, val endedAt: Duration?)

    @Volatile
    private var last = Former(emptySet(), null)

    /** Whether a channel waits. */
    val isAwaited: Flow<Boolean> = turn.map { it != null }.distinctUntilChanged()

    /** Whether [id] is, or was the last time, one that a channel waits for. */
    fun hadTurn(id: String): Boolean = id in last.ids

    /**
     * Whether a channel waited for [id] not long ago, and plays without it since: it gives way to what plays for as long as its schedule puts it off,
     * whoever asks for it. The screens may have, and wait for the download that was given up: theirs would take its place, beside the channel.
     */
    fun wasGivenUp(id: String): Boolean = last.run { id in ids && endedAt != null && elapsed() - endedAt < RefreshSchedule.YIELD }

    /** Whether a channel waits for [id]. */
    fun hasTurn(id: String): Boolean = turn.value?.let { id in it.ids && !it.isOver } == true

    /** Returns once no channel waits. */
    suspend fun over() {
        turn.first { it == null }
    }

    /** The guides [ids] are waited for as long as [wait] runs. It returns once what still downloads let go of its connection, or takes too long to. */
    suspend fun during(ids: Set<String>, wait: suspend () -> Unit) {
        last = Former(ids, null)
        turn.value = Turn(ids)
        try {
            wait()
        } finally {
            last = Former(ids, elapsed())
            turn.value = Turn(ids, isOver = true)
            withContext(NonCancellable) { awaitIdle() }
            turn.value = null
        }
    }

    private suspend fun awaitIdle() {
        withTimeoutOrNull(PlaybackPriority.LONGEST_YIELD) { running.first { it == 0 } }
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
            coroutineScope {
                val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                    turn.first { it != null && (it.isOver || id !in it.ids) }
                    gaveWay = true
                    this@coroutineScope.cancel()
                }
                ensureActive()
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
