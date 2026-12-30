package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.EpisodesSeenContent
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import io.github.zimbrel.qorvel.core.sync.Outbox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** A series a profile watched, and where it stopped the last episode; null once that one was seen to its end. [watchedAt] is when, in milliseconds UTC. */
data class BegunSeries(val series: SeriesEntry, val resume: MovieResume?, val watchedAt: Long)

/** The episode a profile watched last of a series, and when, in milliseconds UTC. */
data class LastWatched(val episodeKey: String, val updatedAt: Long)

/**
 * What each profile watched of the series, on this device: where it stopped each episode, those it saw to their end, and the last one it
 * watched of each series, which stays once that one is seen.
 *
 * @param identity as that of [MovieResumeStore].
 */
class EpisodeResumeStore(private val database: QorvelDatabase, private val clock: Clock, private val ioContext: CoroutineContext, identity: DeviceIdentity? = null) {
    private val elsewhere = StoppedElsewhere(database, identity)
    private val resumes = database.episodeResumeQueries
    private val watched = database.seriesWatchedQueries
    private val seen = database.episodeSeenQueries
    private val outbox = Outbox(database)

    /** Keeps [positionMs] for [profileId] as where the episode stopped, the last one it watched of its series. Does nothing once its source or the profile is deleted. */
    suspend fun write(profileId: String, sourceId: String, seriesKey: String, episodeKey: String, positionMs: Long, durationMs: Long?): Unit = withContext(ioContext) {
        whileBothExist(profileId, sourceId) { now ->
            outbox.noting(resumeOf(profileId, sourceId, seriesKey, episodeKey), SharedRecord.SeriesWatched(profileId, sourceId, seriesKey), atMillis = now) {
                resumes.write(profileId, sourceId, seriesKey, episodeKey, positionMs, durationMs, now)
                watched.write(profileId, sourceId, seriesKey, episodeKey, now)
            }
        }
    }

    /** [profileId] saw the episode to its end: it does not resume any more, and is the last one it watched of its series. As [write], nothing without its source or the profile. */
    suspend fun writeSeen(profileId: String, sourceId: String, seriesKey: String, episodeKey: String): Unit = withContext(ioContext) {
        whileBothExist(profileId, sourceId) { now ->
            outbox.noting(resumeOf(profileId, sourceId, seriesKey, episodeKey), SharedRecord.SeriesWatched(profileId, sourceId, seriesKey), atMillis = now) {
                resumes.deleteOne(profileId, sourceId, seriesKey, episodeKey)
                watched.write(profileId, sourceId, seriesKey, episodeKey, now)
            }
            seen.write(profileId, sourceId, seriesKey, episodeKey, now)
            // Its own field alone: the record holds all those seen of the series.
            outbox.note(listOf(SharedRecord.EpisodesSeen(profileId, sourceId, seriesKey).encode() to EpisodesSeenContent.fieldOf(episodeKey)), emptyList(), now)
        }
    }

    /** The keys of the episodes of [seriesKey] that [profileId] saw to their end, then each time that changes. One it watches again stays one it saw. */
    fun seenOf(profileId: String, sourceId: String, seriesKey: String): Flow<Set<String>> {
        val query = seen.selectBySeries(profileId, sourceId, seriesKey)
        return query.changes().conflate().map { query.executeAsList().toSet() }.distinctUntilChanged().flowOn(ioContext)
    }

    /** When [profileId] last saw the episode to its end, on any device, in milliseconds UTC; null when it never did. */
    suspend fun seenAt(profileId: String, sourceId: String, seriesKey: String, episodeKey: String): Long? =
        withContext(ioContext) { seen.selectOne(profileId, sourceId, seriesKey, episodeKey).executeAsOneOrNull() }

    private fun whileBothExist(profileId: String, sourceId: String, write: (now: Long) -> Unit) = database.transaction {
        if (database.profileQueries.selectIsChild(profileId).executeAsOneOrNull() == null) return@transaction
        if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() == null) return@transaction
        write(clock.now().toEpochMilliseconds())
    }

    suspend fun read(profileId: String, sourceId: String, seriesKey: String, episodeKey: String): MovieResume? = withContext(ioContext) {
        database.transactionWithResult {
            val stopped = resumes.selectOne(profileId, sourceId, seriesKey, episodeKey, ::MovieResume).executeAsOneOrNull()
            stopped?.let { named(profileId, sourceId, seriesKey, mapOf(episodeKey to it)).getValue(episodeKey) }
        }
    }

    /** In a transaction. */
    private fun named(profileId: String, sourceId: String, seriesKey: String, stopped: Map<String, MovieResume>): Map<String, MovieResume> {
        val records = stopped.keys.associateWith { resumeOf(profileId, sourceId, seriesKey, it) }
        val named = elsewhere.named(stopped.mapKeys { (key, _) -> records.getValue(key) })
        return stopped.mapValues { (key, _) -> named.getValue(records.getValue(key)) }
    }

    /** Where [profileId] stopped the episodes of [seriesKey], by their keys, then each time that changes. */
    fun ofSeries(profileId: String, sourceId: String, seriesKey: String): Flow<Map<String, MovieResume>> {
        val query = resumes.selectBySeries(profileId, sourceId, seriesKey) { key, position, duration, at -> key to MovieResume(position, duration, at) }
        return query.changes().conflate().map { database.transactionWithResult { named(profileId, sourceId, seriesKey, query.executeAsList().toMap()) } }.distinctUntilChanged().flowOn(ioContext)
    }

    /** The key of the last episode of [seriesKey] that [profileId] watched, null when it watched none. */
    suspend fun last(profileId: String, sourceId: String, seriesKey: String): String? =
        withContext(ioContext) { watched.selectLast(profileId, sourceId, seriesKey).executeAsOneOrNull() }

    /**
     * Takes [seriesKey] out of those [profileId] watched, and returns what [putBack] needs: null when it was none of them. What it saw of its
     * episodes and where it stopped them stay; the series is one of them again as soon as an episode is watched.
     */
    suspend fun take(profileId: String, sourceId: String, seriesKey: String): LastWatched? = withContext(ioContext) {
        database.transactionWithResult {
            watched.selectOne(profileId, sourceId, seriesKey, ::LastWatched).executeAsOneOrNull()?.also {
                outbox.noting(SharedRecord.SeriesWatched(profileId, sourceId, seriesKey), atMillis = clock.now().toEpochMilliseconds()) { watched.deleteOne(profileId, sourceId, seriesKey) }
            }
        }
    }

    /** Puts [taken] back with its date, so in its place. Does nothing where the series was watched again since, nor once its source or the profile is deleted. */
    suspend fun putBack(profileId: String, sourceId: String, seriesKey: String, taken: LastWatched): Unit = withContext(ioContext) {
        whileBothExist(profileId, sourceId) { now ->
            if (watched.selectOne(profileId, sourceId, seriesKey).executeAsOneOrNull() != null) return@whileBothExist
            // The change is of now, or its taking away would win over it.
            outbox.noting(SharedRecord.SeriesWatched(profileId, sourceId, seriesKey), atMillis = now) {
                watched.write(profileId, sourceId, seriesKey, taken.episodeKey, taken.updatedAt)
            }
        }
    }

    /** The series of [sourceId] that [profileId] watched and its catalogue still has, the last one first, then each time that changes. */
    fun begun(profileId: String, sourceId: String): Flow<List<BegunSeries>> {
        val query = watched.selectBegun(profileId, sourceId) { key, name, category, position, duration, at ->
            BegunSeries(SeriesEntry(key, name, category), position?.let { MovieResume(it, duration, at) }, at)
        }
        return query.changes().conflate().map { query.executeAsList() }.distinctUntilChanged().flowOn(ioContext)
    }

    private fun resumeOf(profileId: String, sourceId: String, seriesKey: String, episodeKey: String) =
        SharedRecord.Resume(profileId, ResumeTarget.Episode(sourceId, seriesKey, episodeKey))
}
