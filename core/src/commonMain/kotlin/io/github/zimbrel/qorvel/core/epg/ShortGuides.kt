package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.db.ChannelGuide
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.ShortProgramme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Completes what the guides show with what the providers themselves say is on, for the channels on screen that no guide
 * covers: a new source shows programmes before its guide is there. A guide always goes first, a hole in it included.
 *
 * The answers stay in memory: stored with the guides, they would pass for one.
 *
 * @param scope where the requests run, to their end: a provider is not asked twice because the screen moved.
 * A source whose provider fails one request is asked nothing for [REST]: a burst of requests it refuses may have the account
 * barred. The other sources are asked on.
 *
 * @param ask what the provider of a channel says, its times as they are to be shown; null when it cannot be asked now, for it to be
 * tried again soon. A failure counts as an answer without a programme.
 */
class ShortGuides(private val scope: CoroutineScope, private val clock: Clock, private val ask: suspend (channel: Channel) -> List<ShortProgramme>?) {

    private class Answer(val at: Instant, val programmes: List<ShortProgramme>)

    /** What is known of one channel. */
    private class Held {
        /** Held by whoever asks for it. */
        val turn = Mutex()
        var request: Deferred<Boolean>? = null

        @Volatile
        var answer: Answer? = null

        val programmes get() = answer?.programmes.orEmpty()
    }

    private val screens = MutableStateFlow(0)
    private val requests = Semaphore(AT_ONCE)
    private val guard = Mutex()
    private val held = LinkedHashMap<Channel, Held>()

    /** No request of a source before then, by its identifier: its provider failed one. */
    private val restsUntil = HashMap<String, Instant>()

    /** Providers are asked as long as one caller is there: a screen in front. */
    suspend fun whileShown(): Nothing {
        screens.update { it + 1 }
        try {
            awaitCancellation()
        } finally {
            screens.update { it - 1 }
        }
    }

    /** What [channel] shows: [guide], what its guide gives, as long as it gives anything. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun onAir(channel: Channel, guide: Flow<OnAir>): Flow<OnAir> = guide.transformLatest { read ->
        if (read.isCovered) emit(read) else emitAll(follow(channel).map { if (it.isEmpty()) read else it.onAir(clock.now()) })
    }.distinctUntilChanged()

    /** The [programmes] its guide gives [channel], in the same way: [guide] alone tells whether it covers the channel. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun around(channel: Channel, guide: Flow<OnAir>, programmes: Flow<List<ListedProgramme>>): Flow<List<ListedProgramme>> =
        guide.map { it.isCovered }.distinctUntilChanged().transformLatest { isCovered ->
            emitAll(if (isCovered) programmes else combine(programmes, follow(channel)) { read, short -> short.around(clock.now()).ifEmpty { read } })
        }.distinctUntilChanged()

    private val OnAir.isCovered get() = current != null || next.isNotEmpty()

    /** What the provider says of [channel], again each time one programme follows another. It is asked once the screen stays on it. */
    private fun follow(channel: Channel): Flow<List<ShortProgramme>> = flow {
        val held = heldOf(channel)
        emit(held.programmes)
        delay(STAYS_AFTER)
        while (true) {
            screens.first { it > 0 }
            // A request takes time: what is over goes before it.
            emit(held.programmes)
            val isAnswered = held.turn.withLock { !held.isDue() || request(channel, held) }
            emit(held.programmes)
            val now = clock.now()
            val change = held.programmes.flatMap { listOf(it.start, it.stop) }.filter { it > now }.minOrNull()
            delay(if (isAnswered) (change?.let { it - now } ?: CLOCK_CHECK).coerceIn(1.seconds, CLOCK_CHECK) else SOON)
        }
    }

    private suspend fun heldOf(channel: Channel): Held = guard.withLock {
        // Put back last: the first one is that read the longest ago.
        (held.remove(channel) ?: Held()).also {
            held[channel] = it
            if (held.size > KEPT) held.remove(held.keys.first())
        }
    }

    /** Whether the provider may tell something new: long after it was asked, unless what is next is known. */
    private fun Held.isDue(): Boolean {
        val last = answer ?: return true
        if (true) return true
        val now = clock.now()
        return now < last.at || (now >= last.at + ASKED_AGAIN_AFTER && programmes.none { it.start > now })
    }

    /** Asks for [channel], or waits for the request under way; false when it could not be asked. */
    private suspend fun request(channel: Channel, held: Held): Boolean {
        val request = held.request?.takeIf { it.isActive } ?: run {
            if (isResting(channel)) return false
            requests.acquire()
            // The screen may have gone, or the provider failed, while this one waited for its turn.
            if (screens.value == 0 || isResting(channel)) {
                requests.release()
                return false
            }
            scope.async {
                try {
                    val programmes = answerOf(channel)
                    if (programmes != null) held.answer = held.after(programmes)
                    programmes != null
                } finally {
                    requests.release()
                }
            }.also { held.request = it }
        }
        return request.await()
    }

    /** An answer without a programme leaves those known that are not over: the provider may only have failed. */
    private fun Held.after(read: List<ShortProgramme>): Answer {
        val now = clock.now()
        fun List<ShortProgramme>.toCome() = filter { it.stop > now }
        return Answer(now, read.toCome().take(KEPT_OF_AN_ANSWER).ifEmpty { programmes.toCome() })
    }

    private suspend fun answerOf(channel: Channel): List<ShortProgramme>? {
        // Null is an answer of its own: what runs out of time gives an empty one.
        var answer: List<ShortProgramme>? = emptyList()
        withTimeoutOrNull(LONGEST_REQUEST) {
            answer = try {
                // A provider may give a programme twice: a start stands for one in the lists, as in a guide.
                ask(channel)?.distinctBy { it.start }?.sortedBy { it.start }
            } catch (e: CancellationException) {
                throw e
            } catch (_: NetException.Behind) {
                // Not the provider's doing: asked again soon, once the app is in front.
                null
            } catch (_: NetException.Resting) {
                // Not sent, so no answer: asked again once the server has rested, which takes nothing of it until then.
                null
            } catch (_: Exception) {
                guard.withLock { restsUntil[channel.sourceId] = clock.now() + REST }
                emptyList()
            }
        }
        return answer
    }

    private suspend fun isResting(channel: Channel): Boolean = guard.withLock { restsUntil[channel.sourceId] }?.let { clock.now() < it } == true

    private fun List<ShortProgramme>.onAir(now: Instant) = OnAir(
        guideChannel = null,
        current = lastOrNull { it.start <= now && now < it.stop }?.shown(),
        next = filter { it.start > now }.take(OnAir.NEXT).map { it.shown() },
    )

    private fun List<ShortProgramme>.around(now: Instant) =
        filter { it.stop > now - ChannelGuide.BEFORE && it.start < now + ChannelGuide.AFTER }.map { ListedProgramme(it.start, it.stop, it.title) }

    private fun ShortProgramme.shown() = ShownProgramme(start, stop, title, summary, categories = emptyList())

    private companion object {
        /** Requests under way at a time, whatever the sources: the provider also sends what plays. */
        const val AT_ONCE = 2

        /** Channels kept, far more than a screen shows. */
        const val KEPT = 500

        /** Programmes kept for one channel: a provider may send its whole guide, whatever it is asked. */
        const val KEPT_OF_AN_ANSWER = 2 * ShortProgramme.ASKED

        /** Longer than a channel stays on screen when the viewer zaps through. */
        val STAYS_AFTER = 400.milliseconds

        /** Short: one that drags on holds back those of the other channels. */
        val LONGEST_REQUEST = 10.seconds
        val ASKED_AGAIN_AFTER = 30.minutes

        /** Without a request after a failure: longer than a burst a panel watches for. */
        val REST = 5.minutes
        val SOON = 2.seconds
        val CLOCK_CHECK = 30.seconds
    }
}
