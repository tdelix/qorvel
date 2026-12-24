package io.github.zimbrel.qorvel.spec.store

/** The position in a journal, opaque to the client: a sequence number on some storages, a table of segments on others. */
class Cursor(val value: String) {
    override fun equals(other: Any?) = other is Cursor && other.value == value
    override fun hashCode() = value.hashCode()
    override fun toString() = "Cursor($value)"
}

/** A published snapshot: the attachment that holds the state, the sealed header, and the journal position it covers. */
class SnapshotRef(val blob: String, val header: ByteArray, val covers: Cursor)

/** One page of a read: the entries as they were received, the cursor to give next time, whether more follow, the latest snapshot. */
class Page(val entries: List<ByteArray>, val cursor: Cursor, val more: Boolean, val snapshot: SnapshotRef?)

class Versioned<out T>(val version: Long, val value: T)

/** What a storage refuses, with the stable code of `spec/api/sync-v1.yaml`. */
enum class StoreError(val code: String) {
    Malformed("malformed"),
    TooLarge("too_large"),
    EntryExists("entry_exists"),
    BlobExists("blob_exists"),
    BlobMissing("blob_missing"),
    SnapshotOlder("snapshot_older"),
    CursorInvalid("cursor_invalid"),

    /** A new entry or snapshot is sealed under an epoch earlier than that of the keyring in force; nothing was stored. */
    EpochOlder("epoch_older"),

    /** A new entry or snapshot says an epoch later than that of the keyring in force; nothing was stored. */
    EpochNewer("epoch_newer"),
}

class StoreException(val error: StoreError) : Exception(error.code)

/** Limits fixed by `spec/api/sync-v1.yaml`. */
object Limits {
    const val ENTRY_BYTES = 1_048_576
    const val BLOB_BYTES = 52_442_425L
    const val BATCH = 100
    const val PAGE = 500
    const val DEFAULT_PAGE = 200
    const val SNAPSHOT_PURGE_DAYS = 30L

    /** How long an attachment sent for an entry waits for it. */
    const val PENDING_DAYS = 30L
}

/**
 * The storage of one vault, as a device sees it. Entries, keyrings and snapshot headers are the sealed bytes of
 * `spec/crypto/format-v1.md`: a storage reads the few clear fields (identifier and epoch of an entry, vault, version and hash
 * of a keyring) and never the content.
 */
interface SyncStore {
    /**
     * Adds the entries, all or none; an identifier already there with the same bytes is not stored twice. Never rewrites. [blobs] are the attachments the
     * entries of this batch name, sent with `forEntry`: the storage keeps them from then on. One of them that is not there refuses the batch
     * ([StoreError.BlobMissing]) unless every entry of it is stored already, which is answered as the first time was.
     */
    suspend fun append(entries: List<ByteArray>, blobs: List<String> = emptyList()): Cursor

    /** The entries after [after] (all of them without it), in the order the storage received them. */
    suspend fun readSince(after: Cursor?, limit: Int = Limits.DEFAULT_PAGE): Page

    /** Publishes a snapshot whose attachment is already stored; what it covers is deleted 30 days later. */
    suspend fun putSnapshot(snapshot: SnapshotRef)

    /**
     * Stores an attachment once, from [chunks]. Nothing is visible before the last byte arrived: a source that fails, or whose total is
     * not [size], leaves nothing. A [size] over the limit is refused without reading. With [forEntry] it waits for an entry that names it
     * (see [append]); after 30 days without one it is deleted when the next attachment is sent, or when
     * room is lacking. Sent again with the same bytes, it waits 30 days more, unless an entry named it.
     */
    suspend fun putBlob(id: String, size: Long, chunks: Sequence<ByteArray>, forEntry: Boolean = false)

    suspend fun getBlob(id: String): ByteArray?

    /** The keyring in force. */
    suspend fun keyring(): Versioned<ByteArray>

    /** One version of the keyring: every version is kept. */
    suspend fun keyringVersion(version: Long): ByteArray?

    /** Every keyring written for [version]: one on a storage with compare-and-swap, several when a fork was written. */
    suspend fun keyringBranches(version: Long): List<ByteArray>

    /** Puts [next] in force when [expected] is still the version in force; false when another came first. */
    suspend fun swapKeyring(expected: Long, next: ByteArray): Boolean
}

suspend fun SyncStore.putBlob(id: String, bytes: ByteArray) = putBlob(id, bytes.size.toLong(), sequenceOf(bytes))

/** The change of recovery code, kept apart from [SyncStore]: its suite is to be reviewed once the security review of the protocol is done. */
interface RecoveryStore {
    /** The vault whose pointer is the SHA-256 of this recovery token, if any. */
    suspend fun findVault(recoveryHash: ByteArray): String?

    /** Puts [keyring] in force and replaces the pointer by [newRecoveryHash], in one step; the old pointer is erased. */
    suspend fun changeRecovery(expected: Long, keyring: ByteArray, newRecoveryHash: ByteArray): RecoveryOutcome
}

enum class RecoveryOutcome { Changed, KeyringChanged, Refused }
