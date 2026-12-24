package io.github.zimbrel.qorvel.core.movies

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What is told of the movies the remote rests on, for which nobody asked: one request at a time, [AT_MOST] in any [WINDOW] whatever the
 * providers, those that were stopped included, and none to a provider for [SILENCE] once it failed one.
 *
 * One for the whole app: a source or a profile that changes starts no new count.
 */
class BrowsedMovieDetails internal constructor(private val time: TimeSource.WithComparableMarks) {
    constructor() : this(TimeSource.Monotonic)

    /** Held by the one that asks, or that waits for its place: leaving its movie lets the next one in. */
    private val turn = Mutex()

    /** When the last requests were made, the first one first. */
    private val made = ArrayDeque<ComparableTimeMark>()
    private val silentUntil = HashMap<String, ComparableTimeMark>()

    /**
     * What is told of the movie [key] of [sourceId]: from what [held] keeps, else from [ask], whose answer it keeps for the sheet of the
     * movie. Null when nothing can be told, never a failure. It waits for its place in the coroutine of the caller, holding nothing else.
     *
     * @param alone runs what asks when it may, as many times as it takes.
     */
    suspend fun of(
        held: HeldMovieDetails, sourceId: String, key: String,
        alone: suspend (ask: suspend () -> MovieDetails) -> MovieDetails, ask: suspend () -> MovieDetails,
    ): MovieDetails? = held.told(sourceId, key) ?: turn.withLock {
        if (silentUntil[sourceId]?.hasNotPassedNow() == true) return null
        while (true) delay(untilAPlace() ?: break)
        try {
            held.browsed(sourceId, key) {
                alone {
                    // Asked again after it was stopped: that one counts too.
                    if (untilAPlace() != null) throw NetException.Resting()
                    made += time.markNow()
                    ask()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: NetException.Behind) {
            null
        } catch (_: NetException.Resting) {
            null
        } catch (_: Exception) {
            silentUntil[sourceId] = time.markNow() + SILENCE
            null
        }
    }

    /** How long before another request may be made, null when it may now. */
    private fun untilAPlace() = if (made.size < AT_MOST) null else {
        val left = WINDOW - made[made.size - AT_MOST].elapsedNow()
        while (made.size > AT_MOST) made.removeFirst()
        left.takeIf { it.isPositive() }
    }

    companion object {
        internal const val AT_MOST = 10
        internal val WINDOW = 1.minutes
        internal val SILENCE = 5.minutes
    }
}
