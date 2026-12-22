package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** A series a profile watched, and where it stopped the last episode; null once that one was seen to its end. */
data class BegunSeries(val series: SeriesEntry, val resume: MovieResume?)

/**
 * What each profile watched of the series, on this device: where it stopped each episode, and the last one it watched of each series, which
 * stays once that one is seen.
 */
class EpisodeResumeStore(private val database: QorvelDatabase, private val clock: Clock, private val ioContext: CoroutineContext) {
    private val resumes = database.episodeResumeQueries
    private val watched = database.seriesWatchedQueries

    /** Keeps [positionMs] for [profileId] as where the episode stopped, the last one it watched of its series. Does nothing once its source or the profile is deleted. */
    suspend fun write(profileId: String, sourceId: String, seriesKey: String, episodeKey: String, positionMs: Long, durationMs: Long?): Unit = withContext(ioContext) {
        database.transaction {
            if (database.profileQueries.selectIsChild(profileId).executeAsOneOrNull() == null) return@transaction
            if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() == null) return@transaction
            val now = clock.now().toEpochMilliseconds()
            resumes.write(profileId, sourceId, seriesKey, episodeKey, positionMs, durationMs, now)
            watched.write(profileId, sourceId, seriesKey, episodeKey, now)
        }
    }

    suspend fun read(profileId: String, sourceId: String, seriesKey: String, episodeKey: String): MovieResume? = withContext(ioContext) {
        resumes.selectOne(profileId, sourceId, seriesKey, episodeKey, ::MovieResume).executeAsOneOrNull()
    }

    /** Where [profileId] stopped the episodes of [seriesKey], by their keys, then each time that changes. */
    fun ofSeries(profileId: String, sourceId: String, seriesKey: String): Flow<Map<String, MovieResume>> {
        val query = resumes.selectBySeries(profileId, sourceId, seriesKey) { key, position, duration, at -> key to MovieResume(position, duration, at) }
        return query.changes().conflate().map { query.executeAsList().toMap() }.distinctUntilChanged().flowOn(ioContext)
    }

    /** The key of the last episode of [seriesKey] that [profileId] watched, null when it watched none. */
    suspend fun last(profileId: String, sourceId: String, seriesKey: String): String? =
        withContext(ioContext) { watched.selectLast(profileId, sourceId, seriesKey).executeAsOneOrNull() }

    /** The series of [sourceId] that [profileId] watched and its catalogue still has, the last one first, then each time that changes. */
    fun begun(profileId: String, sourceId: String): Flow<List<BegunSeries>> {
        val query = watched.selectBegun(profileId, sourceId) { key, name, category, position, duration, at ->
            BegunSeries(SeriesEntry(key, name, category), position?.let { MovieResume(it, duration, at) })
        }
        return query.changes().conflate().map { query.executeAsList() }.distinctUntilChanged().flowOn(ioContext)
    }

    /** The episode does not resume any more: seen to its end, or hardly begun. */
    suspend fun clear(profileId: String, sourceId: String, seriesKey: String, episodeKey: String): Unit = withContext(ioContext) {
        resumes.deleteOne(profileId, sourceId, seriesKey, episodeKey)
    }
}
