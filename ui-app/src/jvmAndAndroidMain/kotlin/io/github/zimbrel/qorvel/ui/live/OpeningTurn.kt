package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Holds back the first channel of each opening while the lists and the guides that are late are refreshed, [LIMIT] at most, reading which they are included: the channel
 * plays from then on as long as the app is in front, and the refreshes give way to it. Nothing is held back when nothing is late, nor
 * once the viewer asks for a channel, nor in the small window, where nothing is refreshed. On the main thread.
 *
 * @param begin tells what is late and has its turn; the refreshes may run after it only.
 * @param settled waits for the end of what [begin] told.
 * @param giveBack is told of the same when the viewer left while it was waited for, cut for no channel, or when the wait was over before it could begin.
 */
class OpeningTurn(
    private val scope: CoroutineScope,
    private val begin: suspend () -> Set<String>,
    private val settled: suspend (Set<String>) -> Unit,
    private val giveBack: suspend (Set<String>) -> Unit,
) {
    private val updating = MutableStateFlow(false)
    private var isBegun = false
    private var isAlone = false
    private var isOpen = false

    /** Whether the refreshes may run: in front only, not before [begin] told which where it is asked, and not while the picture is alone. */
    val mayUpdate: StateFlow<Boolean> = updating.asStateFlow()

    private var job: Job? = null

    /** The job of the opening before, which may still have something to give back. */
    private var former: Job? = null

    /** The wait of this opening; once over, whether it is because the app was left. Read by what waits for it, on any thread. */
    @Volatile
    private var turn = CompletableDeferred(false)
    private var first: Channel? = null

    /** The app came in front. */
    fun opened() {
        if (isOpen) return
        isOpen = true
        // Nothing is refreshed beside the picture alone: it waits for nothing, and what is late keeps its turn for the next opening.
        if (isAlone) turn.complete(false) else begins()
    }

    private fun begins() {
        val own = CompletableDeferred<Boolean>()
        turn = own
        first = null
        val before = former
        job = scope.launch {
            // From the start: whatever it takes to know what is late is part of the wait, and does not hold the channel back longer.
            val end = launch { delay(LIMIT); own.complete(false) }
            var hadTurn = false
            before?.join()
            // To its end: what it gives a turn to is known, even once the app is left.
            val late = withContext(NonCancellable) { orNothing { begin() } }.orEmpty()
            try {
                ensureActive()
                // Reading them may have taken the whole wait: none of it was then for them.
                hadTurn = !own.isCompleted
                isBegun = true
                update()
                if (late.isNotEmpty() && hadTurn) merge(flow { emit(orNothing { settled(late) }) }, flow { emit(end.join()) }).first()
                own.complete(false)
            } finally {
                end.cancel()
                if (own.isCompleted && late.isNotEmpty()) withContext(NonCancellable) { if (!hadTurn || own.await()) orNothing { giveBack(late) } }
            }
        }
    }

    /** The schedule tells of what cannot be read: a channel does not wait for it. */
    private suspend fun <T> orNothing(step: suspend () -> T): T? = try {
        step()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** The app went behind another: nothing is refreshed any more, nor waited for. */
    fun left() {
        isOpen = false
        isBegun = false
        update()
        turn.complete(true)
        job?.cancel()
        former = job ?: former
        job = null
    }

    /** The picture went alone into the small window of the system, or came back: the same opening goes on, and holds nothing back again. */
    fun alone(isAlone: Boolean) {
        this.isAlone = isAlone
        // Opened alone, the picture plays: a turn would be spent on refreshes that give way to it. They come as beside any channel.
        if (!isAlone && isOpen && job == null) isBegun = true
        update()
    }

    private fun update() {
        updating.value = isBegun && !isAlone
    }

    /** Before the address of [channel] is asked for. Another one than the first is one the viewer asked for. */
    suspend fun before(channel: Channel) {
        if (first == null) first = channel else if (first != channel) skip()
        turn.await()
    }

    /** Returns once channels may play. */
    suspend fun over() {
        turn.await()
    }

    /** The viewer asks for a channel: it does not wait. */
    fun skip() {
        turn.complete(false)
    }

    companion object {
        /**
         * Enough for a list of 10 000 channels (6 s on the bench, its download included) and an ordinary guide; not for a guide of 1 000
         * channels over 7 days (17 s there), which nobody would wait for before a picture.
         */
        val LIMIT = 8.seconds
    }
}
