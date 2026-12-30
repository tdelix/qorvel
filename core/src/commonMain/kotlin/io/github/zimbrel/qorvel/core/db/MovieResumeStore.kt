package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.MoviesSeenContent
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.sync.Outbox
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/**
 * Where a profile stopped a movie: [durationMs] is null when the player did not know it; [updatedAt] in milliseconds UTC. [stoppedOn] is the
 * name of the other device of the household that it was stopped on, empty when it gave none, and null when it was on this one.
 */
data class MovieResume(val positionMs: Long, val durationMs: Long?, val updatedAt: Long, val stoppedOn: String? = null)

/** A movie a profile began, and where it stopped it. */
data class BegunMovie(val movie: MovieEntry, val resume: MovieResume)

/**
 * The movies each profile began, a row per movie: the last position written wins, whether by this device or by another of the household. And
 * those it saw to their end.
 *
 * @param identity tells this device from the others of the household; null where none is ever to be named.
 */
class MovieResumeStore(private val database: QorvelDatabase, private val clock: Clock, private val ioContext: CoroutineContext, identity: DeviceIdentity? = null) {
    private val elsewhere = StoppedElsewhere(database, identity)
    private val queries = database.movieResumeQueries
    private val seen = database.movieSeenQueries
    private val outbox = Outbox(database)

    /** Keeps [positionMs] for [profileId] as where the movie stopped. Does nothing once its source or the profile is deleted. */
    suspend fun write(profileId: String, sourceId: String, movieKey: String, positionMs: Long, durationMs: Long?): Unit = withContext(ioContext) {
        database.transaction {
            if (database.profileQueries.selectIsChild(profileId).executeAsOneOrNull() == null) return@transaction
            if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() == null) return@transaction
            val now = clock.now().toEpochMilliseconds()
            outbox.noting(recordOf(profileId, sourceId, movieKey), atMillis = now) {
                queries.write(profileId, sourceId, movieKey, positionMs, durationMs, now)
            }
        }
    }

    suspend fun read(profileId: String, sourceId: String, movieKey: String): MovieResume? = withContext(ioContext) {
        database.transactionWithResult { resumeOf(profileId, sourceId, movieKey) }
    }

    /** As [read], then each time that changes, by this device or by another. */
    fun follow(profileId: String, sourceId: String, movieKey: String): Flow<MovieResume?> =
        queries.selectOne(profileId, sourceId, movieKey).changes().conflate().map { database.transactionWithResult { resumeOf(profileId, sourceId, movieKey) } }.distinctUntilChanged().flowOn(ioContext)

    /** In a transaction. */
    private fun resumeOf(profileId: String, sourceId: String, movieKey: String): MovieResume? = queries.selectOne(profileId, sourceId, movieKey, ::MovieResume).executeAsOneOrNull()
        ?.let { elsewhere.named(mapOf(recordOf(profileId, sourceId, movieKey) to it)).values.single() }

    /** The movies of [sourceId] that [profileId] began and its catalogue still has, the last one first, then each time that changes. */
    fun begun(profileId: String, sourceId: String): Flow<List<BegunMovie>> {
        val query = queries.selectBegun(profileId, sourceId) { key, name, category, extension, position, duration, at ->
            BegunMovie(MovieEntry(key, name, category, extension), MovieResume(position, duration, at))
        }
        return query.changes().conflate().map { database.transactionWithResult { named(profileId, sourceId, query.executeAsList()) } }.distinctUntilChanged().flowOn(ioContext)
    }

    /** In a transaction. */
    private fun named(profileId: String, sourceId: String, begun: List<BegunMovie>): List<BegunMovie> {
        val resumes = elsewhere.named(begun.associate { recordOf(profileId, sourceId, it.movie.key) to it.resume })
        return begun.map { it.copy(resume = resumes.getValue(recordOf(profileId, sourceId, it.movie.key))) }
    }

    /**
     * [profileId] saw the movie to its end: it does not resume any more, and stays one it saw when it watches it again. One it takes out itself goes through
     * [take]. As [write], nothing without its source or the profile.
     */
    suspend fun writeSeen(profileId: String, sourceId: String, movieKey: String): Unit = withContext(ioContext) {
        database.transaction {
            if (database.profileQueries.selectIsChild(profileId).executeAsOneOrNull() == null) return@transaction
            if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() == null) return@transaction
            delete(profileId, sourceId, movieKey)
            val now = clock.now().toEpochMilliseconds()
            seen.write(profileId, sourceId, movieKey, now)
            // Its own field alone: the record holds all those seen of the source.
            outbox.note(listOf(SharedRecord.MoviesSeen(profileId, sourceId).encode() to MoviesSeenContent.fieldOf(movieKey)), emptyList(), now)
        }
    }

    /** When [profileId] last saw the movie to its end, on any device, in milliseconds UTC; null when it never did. */
    suspend fun seenAt(profileId: String, sourceId: String, movieKey: String): Long? =
        withContext(ioContext) { seen.selectOne(profileId, sourceId, movieKey).executeAsOneOrNull() }

    /** Forgets where [profileId] stopped the movie, and returns it for [putBack]: null when it had not begun it. */
    suspend fun take(profileId: String, sourceId: String, movieKey: String): MovieResume? = withContext(ioContext) {
        database.transactionWithResult {
            queries.selectOne(profileId, sourceId, movieKey).executeAsOneOrNull()?.let {
                delete(profileId, sourceId, movieKey)
                MovieResume(it.position_ms, it.duration_ms, it.updated_at)
            }
        }
    }

    /** Puts [taken] back with its date, so in its place among those begun. Does nothing where the movie was begun again since, nor once its source or the profile is deleted. */
    suspend fun putBack(profileId: String, sourceId: String, movieKey: String, taken: MovieResume): Unit = withContext(ioContext) {
        database.transaction {
            if (database.profileQueries.selectIsChild(profileId).executeAsOneOrNull() == null) return@transaction
            if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() == null) return@transaction
            if (queries.selectOne(profileId, sourceId, movieKey).executeAsOneOrNull() != null) return@transaction
            outbox.noting(recordOf(profileId, sourceId, movieKey), atMillis = clock.now().toEpochMilliseconds()) {
                queries.write(profileId, sourceId, movieKey, taken.positionMs, taken.durationMs, taken.updatedAt)
            }
        }
    }

    /** In a transaction. */
    private fun delete(profileId: String, sourceId: String, movieKey: String) {
        outbox.noting(recordOf(profileId, sourceId, movieKey), atMillis = clock.now().toEpochMilliseconds()) { queries.deleteOne(profileId, sourceId, movieKey) }
    }

    private fun recordOf(profileId: String, sourceId: String, movieKey: String) = SharedRecord.Resume(profileId, ResumeTarget.Movie(sourceId, movieKey))
}
