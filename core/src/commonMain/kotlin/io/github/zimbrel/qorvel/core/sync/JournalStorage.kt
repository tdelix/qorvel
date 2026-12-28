package io.github.zimbrel.qorvel.core.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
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

    /** The snapshots that are kept, for whoever cannot read the latest one: the storage does not know which can be read. None from one that cannot give them. */
    suspend fun snapshots(): StoredSnapshots

    /** The attachment [id], null when there is none. */
    suspend fun readAttachment(id: String): ByteArray?

    /**
     * Stores [attachment] as [id], then publishes [snapshot], which names it: what the journal holds up to there may be deleted later. False, and the
     * snapshot is left out, when a later one is there already.
     */
    suspend fun publishSnapshot(snapshot: StoredSnapshot, id: String, attachment: ByteArray): Boolean

    /** The keyring in force. */
    suspend fun keyring(): StoredKeyring

    /** The keyrings of [version], none being ever deleted: one, unless two devices wrote it without knowing of one another. */
    suspend fun keyringsOf(version: Long): List<ByteArray>

    /** Puts [next] in force if that of version [expected] still is; false when another one came first. */
    suspend fun replaceKeyring(expected: Long, next: ByteArray): Boolean

    /** Has the storage refuse the device [id] from then on, named as in the keyring. It does nothing for one that the storage does not know. */
    suspend fun dropDevice(id: String)

    /**
     * Emits each time there may be something to read. It connects while it is collected, again by itself after a cut, and neither fails nor ends: each time
     * once [mayConnect] returned.
     */
    fun changes(mayConnect: suspend () -> Unit = {}): Flow<Unit>

    /** Whoever asks waits for an answer, or this device is elsewhere: a storage that is left alone, something else having answered in its place, is asked at the next request. */
    fun askAgain() = Unit

    /** Emits once this storage answers again after something else did in its place, whoever asked it. */
    val answersAgain: Flow<Unit> get() = emptyFlow()
}

/** [position] is where to go on from, opaque; [hasMore] says that there are entries after it. [snapshot] is the latest one, wherever the page is. */
class JournalPage(val entries: List<ByteArray>, val position: String, val hasMore: Boolean, val snapshot: StoredSnapshot? = null)

/** The sealed [header] of a snapshot of the shared state, and the [position] up to which it stands for the journal. */
class StoredSnapshot(val header: ByteArray, val position: String)

/** [all] the snapshots that are kept, the newest first. [isWhole] when no entry was ever deleted: the journal then says everything by itself; null when the storage does not say. */
class StoredSnapshots(val all: List<StoredSnapshot>, val isWhole: Boolean?)

/** The [bytes] of the keyring of [version], as sealed: the storage vouches for none of it. */
class StoredKeyring(val version: Long, val bytes: ByteArray)

/** The storage said that it was [date] in an answer received at [receivedAt], by the clock of this device. */
class StorageContact(val date: Instant, val receivedAt: Instant)

/**
 * @property retryAfter how long the storage asks to be left alone, null when it does not.
 * @property isTokenRefused the storage itself says that it does not know the token of this device. No failure of the network or of the storage says so.
 * @property isFull the storage has no room left for what it was given: it makes some once a snapshot stands for the journal.
 */
class StorageException(
    /** The storage does not know the position given to it: the journal is to be read from its beginning. */
    val isPositionUnknown: Boolean = false,
    val retryAfter: Duration? = null,
    cause: Throwable? = null,
    val isFull: Boolean = false,
    val isTokenRefused: Boolean = false,
) : Exception(if (isPositionUnknown) "The position is unknown" else if (isFull) "The storage is full" else "The storage refused", cause)
