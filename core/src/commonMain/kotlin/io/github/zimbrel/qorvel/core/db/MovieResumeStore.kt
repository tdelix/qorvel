package io.github.zimbrel.qorvel.core.db

import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** Where a profile stopped a movie: [durationMs] is null when the player did not know it; [updatedAt] in milliseconds UTC. */
data class MovieResume(val positionMs: Long, val durationMs: Long?, val updatedAt: Long)

/** The movies each profile began, on this device, a row per movie: the last position written wins. */
class MovieResumeStore(private val database: QorvelDatabase, private val clock: Clock, private val ioContext: CoroutineContext) {
    private val queries = database.movieResumeQueries

    /** Keeps [positionMs] for [profileId] as where the movie stopped. Does nothing once its source or the profile is deleted. */
    suspend fun write(profileId: String, sourceId: String, movieKey: String, positionMs: Long, durationMs: Long?): Unit = withContext(ioContext) {
        database.transaction {
            if (database.profileQueries.selectIsChild(profileId).executeAsOneOrNull() == null) return@transaction
            if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() == null) return@transaction
            queries.write(profileId, sourceId, movieKey, positionMs, durationMs, clock.now().toEpochMilliseconds())
        }
    }

    suspend fun read(profileId: String, sourceId: String, movieKey: String): MovieResume? = withContext(ioContext) {
        queries.selectOne(profileId, sourceId, movieKey).executeAsOneOrNull()?.let { MovieResume(it.position_ms, it.duration_ms, it.updated_at) }
    }

    suspend fun clear(profileId: String, sourceId: String, movieKey: String): Unit = withContext(ioContext) {
        queries.deleteOne(profileId, sourceId, movieKey)
    }
}
