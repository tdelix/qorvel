package io.github.zimbrel.qorvel.core.sync

import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The storage of the journal, as [SyncEngine] sees it. A call is one request, or a few that follow one another, and nothing goes on once it returned.
 * One that fails throws; it throws a [StorageException] when there is more to say than that.
 */
interface JournalStorage {
    /** Tells this storage from another one: how far a journal is read is kept under it. */
    val id: String

    /** What the storage said the time was, in its last answer, whatever the answer was; null before any. */
    val lastContact: StorageContact?

    /** Adds [entries], sealed, all of them or none. An entry that is there already is not added twice. */
    suspend fun append(entries: List<ByteArray>)

    /** At most [limit] entries after [position], from the beginning when it is null, in the order the storage received them. */
    suspend fun readSince(position: String?, limit: Int): JournalPage

    /** The version of the keyring in force. */
    suspend fun keyringVersion(): Long

    /** Emits each time there may be something to read. It connects while it is collected, again by itself after a cut, and neither fails nor ends. */
    fun changes(): Flow<Unit>
}

/** [position] is where to go on from, opaque; [hasMore] says that there are entries after it. */
class JournalPage(val entries: List<ByteArray>, val position: String, val hasMore: Boolean)

/** The storage said that it was [date] in an answer received at [receivedAt], by the clock of this device. */
class StorageContact(val date: Instant, val receivedAt: Instant)

/** @property retryAfter how long the storage asks to be left alone, null when it does not. */
class StorageException(
    /** The storage does not know the position given to it: the journal is to be read from its beginning. */
    val isPositionUnknown: Boolean = false,
    val retryAfter: Duration? = null,
    cause: Throwable? = null,
) : Exception(if (isPositionUnknown) "The position is unknown" else "The storage refused", cause)
