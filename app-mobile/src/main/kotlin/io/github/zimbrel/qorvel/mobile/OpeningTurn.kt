package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Holds back the first channel of each opening while the lists and the guides that are late are refreshed, [LIMIT] at most: the channel
 * plays from then on as long as the app is in front, and the refreshes give way to it. Nothing is held back when nothing is late, nor
 * once the viewer asks for a channel. On the main thread.
 *
 * @param begin tells what is late and has its turn; the refreshes may run after it only.
 * @param settled waits for the end of what [begin] told.
 */
class OpeningTurn(
    private val scope: CoroutineScope,
    private val begin: suspend () -> Set<String>,
    private val settled: suspend (Set<String>) -> Unit,
) {
    private val updating = MutableStateFlow(false)
    private var isBegun = false
    private var isAlone = false

    /** Whether the refreshes may run: in front only, not before [begin] told which, and not while the picture is alone. */
    val mayUpdate: StateFlow<Boolean> = updating.asStateFlow()

    private var job: Job? = null
    private var turn = CompletableDeferred(Unit)
    private var first: Channel? = null

    /** The app came in front. */
    fun opened() {
        if (job != null) return
        val own = CompletableDeferred<Unit>()
        turn = own
        first = null
        job = scope.launch {
            val late = try {
                begin()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The schedule tells of what cannot be read: a channel does not wait for it.
                emptySet()
            }
            isBegun = true
            update()
            if (late.isNotEmpty()) withTimeoutOrNull(LIMIT) { settled(late) }
            own.complete(Unit)
        }
    }

    /** The app went behind another: nothing is refreshed any more, nor waited for. */
    fun left() {
        isBegun = false
        update()
        job?.cancel()
        job = null
        turn.complete(Unit)
    }

    /** The picture went alone into the small window of the system, or came back: the same opening goes on, and holds nothing back again. */
    fun alone(isAlone: Boolean) {
        this.isAlone = isAlone
        update()
        if (!isAlone && job != null) { job?.cancel(); job = null; opened() }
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
    suspend fun over() = turn.await()

    /** The viewer asks for a channel: it does not wait. */
    fun skip() {
        turn.complete(Unit)
    }

    companion object {
        /**
         * Enough for a list of 10 000 channels (6 s on the bench, its download included) and an ordinary guide; not for a guide of 1 000
         * channels over 7 days (17 s there), which nobody would wait for before a picture.
         */
        val LIMIT = 8.seconds
    }
}
