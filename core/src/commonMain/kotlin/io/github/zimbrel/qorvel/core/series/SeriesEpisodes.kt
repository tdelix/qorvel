package io.github.zimbrel.qorvel.core.series

import io.github.zimbrel.qorvel.core.db.EpisodesHeld
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The episodes of the series the viewer opens. The provider is asked for one series at a time, when it is opened and never before, then no
 * more than once in [MAX_AGE] for the same one: what [store] keeps shows at once. [onFailure] is told of
 * what made a request fail.
 */
class SeriesEpisodes(private val store: SeriesStore, private val clock: Clock, private val onFailure: (Exception) -> Unit = {}) {

    /**
     * What is known of the episodes of a series.
     *
     * @param episodes null while none was ever read.
     * @param hasFailed the provider could not be asked, or what it answered could not be read: [episodes] are those of before.
     */
    data class Known(val episodes: List<EpisodeEntry>?, val isReading: Boolean, val hasFailed: Boolean = false)

    private val asking = Mutex()

    /**
     * The episodes of [seriesKey] as they are kept, then as [ask] gives them if they are due. The request is made in the coroutine of the
     * collector: a screen that closes stops it.
     *
     * @param ask null when the provider could not be asked now.
     */
    fun of(sourceId: String, seriesKey: String, ask: suspend () -> List<EpisodeEntry>?): Flow<Known> = flow {
        val held = store.episodes(sourceId, seriesKey)
        if (!isDue(held)) {
            emit(Known(held?.episodes, isReading = false))
            return@flow
        }
        emit(Known(held?.episodes, isReading = true))
        val read = try {
            asking.withLock {
                // Read for another screen while this one waited.
                store.episodes(sourceId, seriesKey)?.takeUnless(::isDue) ?: store.readEpisodes(sourceId, seriesKey, ask)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure(e)
            null
        }
        emit(Known((read ?: held)?.episodes, isReading = false, hasFailed = read == null))
    }

    private fun isDue(held: EpisodesHeld?): Boolean {
        val readAt = held?.readAt ?: return true
        // Also a date to come: the clock was wrong then, or is now.
        return (clock.now() - readAt).let { it.isNegative() || it >= MAX_AGE }
    }

    companion object {
        /** A series that goes on has a new episode a day at most. */
        val MAX_AGE = 1.days
    }
}
