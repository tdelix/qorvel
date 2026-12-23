package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.sync.Outbox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration

/** The channels each profile watched, on this device. */
class WatchHistoryStore(private val database: QorvelDatabase, private val clock: Clock, private val ioContext: CoroutineContext) {
    private val queries = database.historyQueries
    private val outbox = Outbox(database)

    /** Adds [time] to what [profileId] watched of [channel], now the last one. Does nothing once its source or the profile is deleted. */
    suspend fun add(profileId: String, channel: Channel, time: Duration): Unit = withContext(ioContext) {
        database.transaction {
            if (database.isGone(profileId, channel)) return@transaction
            val last = queries.selectLatest(profileId, 1).executeAsOneOrNull()
            // A clock set back must not bring the former channel before this one.
            val after = last?.run { if (source_id == channel.sourceId && channel_key == channel.key) watched_at else watched_at + 1 } ?: 0
            val now = clock.now().toEpochMilliseconds()
            outbox.noting(SharedRecord.History(profileId, channel), atMillis = now) {
                queries.insertMissing(profileId, channel.sourceId, channel.key)
                queries.addWatched(maxOf(now, after), time.inWholeMilliseconds, profileId, channel.sourceId, channel.key)
            }
        }
    }

    /** The channels [profileId] watched, the last one first, then each time their order changes. Some may be gone from its list. */
    fun latest(profileId: String): Flow<List<Channel>> {
        val query = queries.selectLatest(profileId, LATEST)
        return query.changes().map { query.executeAsList().map { Channel(it.source_id, it.channel_key) } }.distinctUntilChanged().flowOn(ioContext)
    }

    /** Forgets every channel [profileId] watched; the other profiles keep theirs. */
    suspend fun clear(profileId: String): Unit = withContext(ioContext) {
        database.transaction {
            queries.deleteByProfile(profileId)
            outbox.noteErasure(profileId, clock.now().toEpochMilliseconds())
        }
    }

    private companion object {
        /** Enough for one of them to be in the list still. */
        const val LATEST = 50L
    }
}

/** Whether the profile [profileId] or the source of [channel] is deleted: a row for one of them would stay for ever. */
internal fun QorvelDatabase.isGone(profileId: String, channel: Channel): Boolean =
    profileQueries.selectIsChild(profileId).executeAsOneOrNull() == null || sourceQueries.selectById(channel.sourceId).executeAsOneOrNull() == null
