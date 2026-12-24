package io.github.zimbrel.qorvel.spec.store

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Duration

/**
 * The reference storage, in memory: what every other storage has to behave like. It also serves as the fake of the client's tests.
 * Sequence numbers are the cursors. [conditionalKeyring] false makes it a storage without compare-and-swap, as a synchronised folder.
 */
class InMemorySyncStore(
    firstKeyring: ByteArray,
    recoveryHash: ByteArray? = null,
    private val clock: Clock = Clock.systemUTC(),
    private val conditionalKeyring: Boolean = true,
    private val purgeDelay: Duration = Duration.ofDays(Limits.SNAPSHOT_PURGE_DAYS),
) : SyncStore, RecoveryStore {
    private class Stored(val seq: Long, val bytes: ByteArray)
    private class Snapshot(val ref: SnapshotRef, val covers: Long, val at: Long)
    private class KeyringVersion(val bytes: ByteArray, val framing: KeyringFraming)

    private val lock = Mutex()
    private val entries = ArrayList<Stored>()
    private val ids = HashMap<String, ByteArray>()
    private val blobs = HashMap<String, ByteArray>()

    /** The attachments sent for an entry that did not come yet, and since when they wait. */
    private val waiting = HashMap<String, Long>()
    private val snapshots = ArrayList<Snapshot>()
    private val keyrings = ArrayList<KeyringVersion>()
    private var lastSeq = 0L
    private var pointer: ByteArray? = recoveryHash
    private val vault: String

    init {
        val framing = requireNotNull(KeyringFraming.parse(firstKeyring)) { "not a keyring" }
        vault = framing.vault
        keyrings += KeyringVersion(firstKeyring, framing)
    }

    private fun purge() {
        val due = clock.millis() - purgeDelay.toMillis()
        val effective = snapshots.filter { it.at <= due }.maxOfOrNull { it.covers } ?: return
        entries.removeAll { it.seq <= effective }
    }

    private fun position(cursor: Cursor): Long {
        val value = cursor.value.toLongOrNull()
        if (value == null || value < 0 || value > lastSeq) throw StoreException(StoreError.CursorInvalid)
        return value
    }

    override suspend fun append(entries: List<ByteArray>, blobs: List<String>): Cursor = lock.withLock {
        if (entries.isEmpty() || entries.size > Limits.BATCH || blobs.size > Limits.BATCH) throw StoreException(StoreError.Malformed)
        val framings = entries.map { entry ->
            if (entry.size > Limits.ENTRY_BYTES) throw StoreException(StoreError.TooLarge)
            EntryFraming.parse(entry) ?: throw StoreException(StoreError.Malformed)
        }
        // All or none: every check before the first write.
        val inBatch = HashMap<String, ByteArray>()
        entries.forEachIndexed { i, bytes ->
            val id = framings[i].id
            val known = ids[id] ?: inBatch[id]
            if (known != null && !known.contentEquals(bytes)) throw StoreException(StoreError.EntryExists)
            inBatch[id] = bytes
        }
        // An entry that is there already stays accepted (a resend after a cut); a new one must be of the key in force.
        val inForce = keyrings.last().framing.epoch
        if (entries.indices.any { framings[it].id !in ids && framings[it].epoch < inForce }) throw StoreException(StoreError.EpochOlder)
        if (entries.indices.any { framings[it].id !in ids && framings[it].epoch > inForce }) throw StoreException(StoreError.EpochNewer)
        val isNew = entries.indices.any { framings[it].id !in ids }
        if (isNew && blobs.any { it !in this.blobs }) throw StoreException(StoreError.BlobMissing)
        waiting -= blobs.toSet()
        entries.forEachIndexed { i, bytes ->
            val id = framings[i].id
            if (id !in ids) {
                ids[id] = bytes
                this.entries += Stored(++lastSeq, bytes)
            }
        }
        Cursor(lastSeq.toString())
    }

    override suspend fun readSince(after: Cursor?, limit: Int): Page = lock.withLock {
        purge()
        if (limit < 1 || limit > Limits.PAGE) throw StoreException(StoreError.Malformed)
        val from = after?.let(::position) ?: 0L
        val later = entries.filter { it.seq > from }
        val page = later.take(limit)
        val next = if (later.size > limit) page.last().seq else maxOf(from, lastSeq)
        Page(page.map { it.bytes }, Cursor(next.toString()), later.size > limit, snapshots.maxByOrNull { it.covers }?.ref)
    }

    override suspend fun putSnapshot(snapshot: SnapshotRef) = lock.withLock {
        if (snapshot.blob !in blobs) throw StoreException(StoreError.BlobMissing)
        val covers = position(snapshot.covers)
        val epoch = EntryFraming.parse(snapshot.header)?.epoch
        if (epoch != null && epoch < keyrings.last().framing.epoch) throw StoreException(StoreError.EpochOlder)
        if (epoch != null && epoch > keyrings.last().framing.epoch) throw StoreException(StoreError.EpochNewer)
        if (snapshots.any { it.covers > covers }) throw StoreException(StoreError.SnapshotOlder)
        snapshots += Snapshot(snapshot, covers, clock.millis())
        Unit
    }

    override suspend fun putBlob(id: String, size: Long, chunks: Sequence<ByteArray>, forEntry: Boolean) {
        if (size < 0 || size > Limits.BLOB_BYTES) throw StoreException(StoreError.TooLarge)
        // Read outside the lock and keep it apart until it is whole.
        val received = java.io.ByteArrayOutputStream()
        for (chunk in chunks) {
            if (received.size() + chunk.size > size) throw StoreException(StoreError.Malformed)
            received.write(chunk)
        }
        if (received.size().toLong() != size) throw StoreException(StoreError.Malformed)
        val bytes = received.toByteArray()
        lock.withLock {
            val known = blobs[id]
            if (known != null && !known.contentEquals(bytes)) throw StoreException(StoreError.BlobExists)
            if (!forEntry) waiting -= id else if (known == null || id in waiting) waiting[id] = clock.millis()
            blobs[id] = bytes
            val before = clock.millis() - Duration.ofDays(Limits.PENDING_DAYS).toMillis()
            val gone = waiting.filterValues { it < before }.keys - snapshots.map { it.ref.blob }.toSet()
            blobs -= gone
            waiting -= gone
        }
    }

    override suspend fun getBlob(id: String): ByteArray? = lock.withLock { blobs[id] }

    override suspend fun keyring(): Versioned<ByteArray> = lock.withLock {
        val inForce = keyrings.last()
        Versioned(inForce.framing.version, inForce.bytes)
    }

    override suspend fun keyringVersion(version: Long): ByteArray? = lock.withLock {
        keyrings.lastOrNull { it.framing.version == version }?.bytes
    }

    override suspend fun keyringBranches(version: Long): List<ByteArray> = lock.withLock {
        keyrings.filter { it.framing.version == version }.map { it.bytes }
    }

    override suspend fun swapKeyring(expected: Long, next: ByteArray): Boolean = lock.withLock {
        val framing = KeyringFraming.parse(next)
        val current = keyrings.last()
        if (framing == null || framing.vault != vault) throw StoreException(StoreError.Malformed)
        // A storage without compare-and-swap cannot tell that another keyring came first: it only checks the chain it knows.
        val base = if (conditionalKeyring) current else keyrings.lastOrNull { it.framing.version == expected } ?: current
        if (conditionalKeyring && current.framing.version != expected) return@withLock false
        if (framing.version != base.framing.version + 1 || !framing.previousHash.contentEquals(sha256(base.bytes))) {
            throw StoreException(StoreError.Malformed)
        }
        keyrings += KeyringVersion(next, framing)
        true
    }

    override suspend fun findVault(recoveryHash: ByteArray): String? = lock.withLock {
        vault.takeIf { pointer?.contentEquals(recoveryHash) == true }
    }

    override suspend fun changeRecovery(expected: Long, keyring: ByteArray, newRecoveryHash: ByteArray): RecoveryOutcome = lock.withLock {
        val framing = KeyringFraming.parse(keyring)
        val current = keyrings.last()
        if (framing == null || framing.vault != vault || current.framing.version != expected ||
            framing.version != expected + 1 || !framing.previousHash.contentEquals(sha256(current.bytes))
        ) {
            return@withLock RecoveryOutcome.KeyringChanged
        }
        keyrings += KeyringVersion(keyring, framing)
        pointer = newRecoveryHash
        RecoveryOutcome.Changed
    }
}
