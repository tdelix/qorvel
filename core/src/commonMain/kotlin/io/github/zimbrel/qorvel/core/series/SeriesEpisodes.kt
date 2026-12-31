package io.github.zimbrel.qorvel.core.series

import io.github.zimbrel.qorvel.core.db.EpisodesHeld
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.ReadEpisodes
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Asks the provider for the episodes of a series; null when it could not be asked now. [isInsisted] as the viewer asks again after a refusal. */
typealias EpisodesAsked = suspend (isInsisted: Boolean) -> ReadEpisodes?

/**
 * The episodes of the series the viewer opens. The provider is asked for one series at a time, when it is opened and never before, then no
 * more than once in [MAX_AGE] for the same one: what [store] keeps shows at once. One said to have none is asked for again after [REST]: a
 * panel may answer nothing for a moment. [onFailure] is told of what made a request fail.
 *
 * After a failure, a series opened again asks nothing for [REST]; the viewer may still ask, once.
 */
class SeriesEpisodes(private val store: SeriesStore, private val clock: Clock, private val onFailure: (Exception) -> Unit = {}) {

    /**
     * What is known of the episodes of a series.
     *
     * @param episodes null while none was ever read.
     * @param hasFailed the provider could not be asked, or what it answered could not be read: [episodes] are those of before.
     * @param mustWait asking again now would send nothing: the viewer has just done it.
     * @param isTooLarge it failed for its size: asking again would give the same.
     * @param isHeldBack the request waits for a stream that stays open longer than one takes to close.
     */
    data class Known(
        val episodes: List<EpisodeEntry>?,
        val isReading: Boolean,
        val hasFailed: Boolean = false,
        val mustWait: Boolean = false,
        val isTooLarge: Boolean = false,
        val isHeldBack: Boolean = false,
    )

    private data class Series(val sourceId: String, val key: String)

    private class Failure(val at: Instant, val wasInsisted: Boolean, val isTooLarge: Boolean)

    private val asking = Mutex()
    private val failures = MutableStateFlow(emptyMap<Series, Failure>())

    /**
     * The episodes of [seriesKey] as they are kept, then as [ask] gives them if they are due. The request is made in the coroutine of the
     * collector: a screen that closes stops it.
     *
     * @param isAskedAgain the viewer has just asked for them after a failure: true once for each time.
     */
    fun of(sourceId: String, seriesKey: String, isAskedAgain: Boolean = false, ask: EpisodesAsked): Flow<Known> = flow {
        val series = Series(sourceId, seriesKey)
        val held = store.episodes(sourceId, seriesKey)
        if (!isDue(held)) {
            emit(Known(held?.episodes, isReading = false))
            return@flow
        }
        val failure = failures.value[series]?.takeIf(::isRecent)
        if (failure != null && (!isAskedAgain || failure.wasInsisted)) {
            emit(Known(held?.episodes, isReading = false, hasFailed = true, mustWait = failure.wasInsisted, isTooLarge = failure.isTooLarge))
            return@flow
        }
        emit(Known(held?.episodes, isReading = true))
        val read = asking.withLock {
            // Read for another screen while this one waited.
            store.episodes(sourceId, seriesKey)?.takeUnless(::isDue) ?: read(series, isInsisted = isAskedAgain, ask)
        }
        val now = if (read == null) failures.value[series] else null
        emit(Known((read ?: held)?.episodes, isReading = false, hasFailed = read == null, mustWait = now?.wasInsisted == true, isTooLarge = now?.isTooLarge == true))
    }

    /** What is known of the failures of [sourceId] is forgotten: the viewer has it read again. */
    fun forget(sourceId: String) = failures.update { all -> all.filterKeys { it.sourceId != sourceId } }

    /** Null after a failure. */
    private suspend fun read(series: Series, isInsisted: Boolean, ask: EpisodesAsked): EpisodesHeld? = try {
        val read = store.readEpisodes(series.sourceId, series.key) {
            try {
                ask(isInsisted)
            } catch (e: NetException.HttpStatus) {
                // The provider does not know the series: it has none for it.
                if (e.code in UNKNOWN_SERIES) ReadEpisodes(emptyList()) else throw e
            }
        }
        failures.update { it - series }
        // Those of before, in the place of the none that was answered.
        if (read != null && isDue(read)) failed(series, isInsisted)
        read?.takeUnless(::isDue)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
        // Neither was sent: the next time asks. A server that rests even for the viewer is to be left alone altogether.
        if (e !is NetException.Behind && (e !is NetException.Resting || isInsisted)) failed(series, isInsisted, isTooLarge = e is XtreamException.SeriesTooLarge)
        null
    }

    private fun failed(series: Series, isInsisted: Boolean, isTooLarge: Boolean = false) =
        failures.update { all -> all.filterValues(::isRecent) + (series to Failure(clock.now(), isInsisted, isTooLarge)) }

    private fun isRecent(failure: Failure): Boolean = (clock.now() - failure.at).let { !it.isNegative() && it < REST }

    private fun isDue(held: EpisodesHeld?): Boolean {
        val readAt = held?.readAt ?: return true
        // Also a date to come: the clock was wrong then, or is now.
        return (clock.now() - readAt).let { it.isNegative() || it >= if (held.episodes.isEmpty()) REST else MAX_AGE }
    }

    companion object {
        /** A series that goes on has a new episode a day at most. */
        val MAX_AGE = 1.days

        /** Without a request for a series after a failure, or after an answer without episodes. */
        val REST = 5.minutes
        private val UNKNOWN_SERIES = setOf(404, 410)
    }
}
