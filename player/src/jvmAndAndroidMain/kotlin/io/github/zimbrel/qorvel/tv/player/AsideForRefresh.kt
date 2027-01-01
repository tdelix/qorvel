package io.github.zimbrel.qorvel.tv.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Has what plays stop while the viewer refreshes its source, or a guide of it, then play again by itself: an account may allow one
 * connection. What is of another source plays on, and what is asked for meanwhile plays at once unless it is of a source being refreshed:
 * it then waits, [CHOSEN_WAITS] at most, and what was stopped [STOPPED_WAITS] at most. The refresh is given up after that.
 *
 * @param lastStream the last stream asked for so far, each having a greater number than those before.
 * @param closed waits until no stream up to this one is open, and fails with a [StreamGate.StillOpenException] rather than let a download run
 * beside one.
 */
class AsideForRefresh(private val lastStream: () -> Long, private val closed: suspend (upTo: Long) -> Unit) {
    /** What waits for a refresh of [source]; [isChosen] when it was asked for during it, and did not play before. */
    private data class Waiting(val source: String, val isChosen: Boolean)

    /**
     * The sources being [refreshed], each as many times as it is, and those of the players, at work or not, by whom each stands for. [left] is, of each
     * source that no longer plays, the last stream asked for as it stopped: its own is closed once those up to it are.
     */
    private data class Uses(
        val refreshed: List<String> = emptyList(),
        val playing: Map<Any, String> = emptyMap(),
        val waiting: Map<Any, Waiting> = emptyMap(),
        val left: Map<String, Long> = emptyMap(),
    ) {
        /** Once [player] stopped what it played, if it did, [last] being the last stream asked for. */
        fun without(player: Any, last: Long): Uses = playing[player]?.let { copy(playing = playing - player, left = left + (it to last)) } ?: this

        fun isPlaying(sources: Set<String>) = playing.values.any { it in sources }
        fun isAwaited(sources: Set<String>) = waiting.values.any { it.source in sources }
        fun isStopped(sources: Set<String>) = waiting.values.any { !it.isChosen && it.source in sources }
        fun isChosen(sources: Set<String>) = waiting.values.any { it.isChosen && it.source in sources }
    }

    private val uses = MutableStateFlow(Uses())

    /** Whether [source], or a guide of it, is being refreshed: a channel of it asked for now would wait, then have the refresh given up. */
    fun isRefreshing(source: String): Boolean = source in uses.value.refreshed

    private val mutableGivenUp = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Tells of each refresh given up for what was to play, whose former list or guide stays: the viewer would take it for a new one. */
    val givenUp: SharedFlow<Unit> = mutableGivenUp.asSharedFlow()

    /**
     * Runs [ask], which asks the provider of these [sources] or of a guide of theirs for something, once what plays of them has stopped and
     * its connection is closed. Cancels it, and throws a [CancellationException], when something waited too long for it; so it does, [ask] not
     * run, when that connection stays open: neither is a failure of the provider.
     */
    suspend fun during(sources: Set<String>, ask: suspend () -> Unit) {
        uses.update { it.copy(refreshed = it.refreshed + sources) }
        var isGivenUp = false
        try {
            coroutineScope {
                val asked = async {
                    // The last stream of these sources may still be closing. One of another source that plays on is not to be waited for.
                    val stopped = uses.first { !it.isPlaying(sources) }
                    val last = if (stopped.playing.isEmpty()) lastStream() else sources.mapNotNull { stopped.left[it] }.maxOrNull()
                    if (last != null) {
                        try {
                            closed(last)
                        } catch (_: StreamGate.StillOpenException) {
                            isGivenUp = true
                            throw CancellationException("the stream is still open")
                        }
                    }
                    ask()
                }
                val giveUp = {
                    isGivenUp = true
                    asked.cancel(CancellationException("given up for what is to play"))
                }
                val limits = launch {
                    launch {
                        // From the first choice, whatever is chosen next: a viewer who looks for a channel is not kept longer.
                        uses.first { it.isChosen(sources) }
                        delay(CHOSEN_WAITS)
                        uses.first { it.isAwaited(sources) }
                        giveUp()
                    }
                    delay(STOPPED_WAITS)
                    // As long as nothing that was stopped waits for it, it may take its time: what is chosen has its own limit.
                    uses.first { it.isStopped(sources) }
                    giveUp()
                }
                // It ends once its connection is let go of, given up or not: nothing plays before.
                asked.await()
                limits.cancel()
            }
        } catch (e: CancellationException) {
            if (isGivenUp) mutableGivenUp.tryEmit(Unit)
            throw e
        } finally {
            uses.update { it.copy(refreshed = sources.fold(it.refreshed) { left, source -> left - source }) }
        }
    }

    /**
     * Runs [play], which asks for a stream of [source] and plays it, whenever that source is not being refreshed, until cancelled. A refresh
     * cancels it, then calls [stop], after which nothing of it may ask for anything; [stop] is called at once when one runs already.
     */
    suspend fun whileFree(source: String, stop: () -> Unit, play: suspend () -> Unit) {
        val player = Any()
        var hasPlayed = false
        // In one go with the look at what is refreshed: a refresh sees the player, or the player sees the refresh.
        fun enters() = source !in uses.getAndUpdate {
            if (source in it.refreshed) it else it.copy(playing = it.playing + (player to source), waiting = it.waiting - player)
        }.refreshed
        fun waits() = lastStream().let { last -> uses.update { it.without(player, last).copy(waiting = it.waiting + (player to Waiting(source, isChosen = !hasPlayed))) } }
        try {
            uses.map { source in it.refreshed }.distinctUntilChanged().collectLatest { isRefreshed ->
                if (!isRefreshed && enters()) {
                    hasPlayed = true
                    play()
                } else {
                    stop()
                    waits()
                }
            }
        } finally {
            val last = lastStream()
            uses.update { it.without(player, last).copy(waiting = it.waiting - player) }
        }
    }

    companion object {
        /** A channel or a movie chosen while its source is refreshed: long enough for a list, short enough for who waits before a screen. */
        val CHOSEN_WAITS = 10.seconds

        /** What played as its refresh was asked for: room for a guide of a hundred megabytes on a usual line. */
        val STOPPED_WAITS = 2.minutes
    }
}
