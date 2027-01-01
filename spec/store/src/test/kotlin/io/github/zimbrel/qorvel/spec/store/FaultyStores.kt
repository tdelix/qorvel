package io.github.zimbrel.qorvel.spec.store

import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

// Storages with exactly one fault each. The suite must fail on every one: see FaultsAreDetectedTest.

/** Drops an entry when another append is under way, as a read-modify-write without a lock does. */
private class LosesEntriesUnderConcurrency(private val inner: SyncStore) : SyncStore by inner {
    private val busy = AtomicInteger(0)

    override suspend fun append(entries: List<ByteArray>, blobs: List<String>): Cursor {
        if (busy.getAndIncrement() > 0) {
            busy.decrementAndGet()
            return Cursor("0")
        }
        try {
            delay(2)
            return inner.append(entries, blobs)
        } finally {
            busy.decrementAndGet()
        }
    }
}

/** Writes a batch entry by entry, so that a refusal in the middle leaves the first ones stored. */
private class WritesHalfABatch(private val inner: SyncStore) : SyncStore by inner {
    override suspend fun append(entries: List<ByteArray>, blobs: List<String>): Cursor {
        if (entries.isEmpty() || entries.size > Limits.BATCH) return inner.append(entries, blobs)
        var cursor: Cursor? = null
        for (entry in entries) cursor = inner.append(listOf(entry), blobs)
        return checkNotNull(cursor)
    }
}

/** Takes an entry that it refuses for its epoch, as [refusal] says, for a success without storing it: the writer believes it is safe, and it is lost. */
private class AcceptsAnEpochWithoutStoring(private val inner: SyncStore, private val refusal: StoreError) : SyncStore by inner {
    override suspend fun append(entries: List<ByteArray>, blobs: List<String>): Cursor = try {
        inner.append(entries, blobs)
    } catch (e: StoreException) {
        if (e.error != refusal) throw e
        inner.readSince(null, 1).cursor
    }
}

/** Skips the first entry after any cursor. */
private class CursorSkipsAnEntry(private val inner: SyncStore) : SyncStore by inner {
    override suspend fun readSince(after: Cursor?, limit: Int): Page {
        val page = inner.readSince(after, limit)
        return if (after != null && page.entries.isNotEmpty()) Page(page.entries.drop(1), page.cursor, page.more, page.snapshot) else page
    }
}

/** Stores a batch without a look at the attachments it names, as a storage that does not know of them would. */
private class ForgetsWhatABatchNames(private val inner: SyncStore) : SyncStore by inner {
    override suspend fun append(entries: List<ByteArray>, blobs: List<String>): Cursor = inner.append(entries)
}

/** Keeps what an interrupted upload had received, visible under the identifier. */
private class ShowsACutAttachment(private val inner: SyncStore) : SyncStore by inner {
    override suspend fun putBlob(id: String, size: Long, chunks: Sequence<ByteArray>, forEntry: Boolean) {
        val received = ByteArrayOutputStream()
        try {
            for (chunk in chunks) received.write(chunk)
        } catch (e: IllegalStateException) {
            inner.putBlob(id, received.size().toLong(), sequenceOf(received.toByteArray()), forEntry)
            throw e
        }
        inner.putBlob(id, size, sequenceOf(received.toByteArray()), forEntry)
    }
}

/** A storage with the swap of a keyring and the pointer of recovery, whose pointer change leaves the old pointer working. */
private class KeepsTheOldPointer(private val inner: InMemorySyncStore, first: ByteArray) : SyncStore by inner, RecoveryStore by inner {
    private val retired = ArrayList<ByteArray>()
    private var current = first

    override suspend fun findVault(recoveryHash: ByteArray): String? =
        inner.findVault(recoveryHash) ?: if (retired.any { it.contentEquals(recoveryHash) }) inner.findVault(current) else null

    override suspend fun changeRecovery(expected: Long, keyring: ByteArray, newRecoveryHash: ByteArray): RecoveryOutcome {
        val outcome = inner.changeRecovery(expected, keyring, newRecoveryHash)
        if (outcome == RecoveryOutcome.Changed) {
            retired += current
            current = newRecoveryHash
        }
        return outcome
    }
}

/** Takes what the words sign whatever they saw in force, as a storage of before that header does: it sets aside, unseen, what came meanwhile. */
private class ForgetsWhatTheWordsSaw(private val inner: InMemorySyncStore) : SyncStore by inner, RecoveryStore by inner {
    override suspend fun swapByWords(expected: Long, inForce: ByteArray, next: ByteArray): Boolean = inner.swapByWords(expected, sha256(inner.keyring().value), next)
}

/** Leaves whoever is not kept, and says that it is done. */
private class CutsNobodyOff(private val inner: InMemorySyncStore) : SyncStore by inner, RecoveryStore by inner {
    override suspend fun keepOnly(kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?): ByteArray? = if (inner.keyringVersion(version) == null) null else sha256(inner.keyring().value)
}

/** Cuts them off before it looks at the keyrings. */
private class CutsOffFirst(private val inner: InMemorySyncStore) : SyncStore by inner, RecoveryStore by inner {
    override suspend fun keepOnly(kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?): ByteArray? {
        inner.keyring().let { inner.keepOnly(kept, it.version, sha256(it.value), noise = null) }
        return inner.keepOnly(kept, version, hash, noise)
    }
}

private val allCapabilities = setOf(
    Capability.Journal, Capability.Blobs, Capability.Snapshots, Capability.KeyringRead, Capability.KeyringSwap,
    Capability.ConditionalKeyring, Capability.ControlledClock,
)

private fun faulty(
    capabilities: Set<Capability> = allCapabilities,
    purgeDelay: Duration = Duration.ofDays(Limits.SNAPSHOT_PURGE_DAYS),
    conditional: Boolean = true,
    wrap: (InMemorySyncStore, ByteArray) -> SyncStore = { store, _ -> store },
): Subject {
    val vault = Sealed.id()
    val first = Sealed.keyring(vault, 1)
    val clock = ManualClock()
    val hash = Sealed.hash()
    val reference = InMemorySyncStore(first, hash, clock, conditional, purgeDelay)
    val store = wrap(reference, hash)
    return Subject(store, vault, first, capabilities, clock::advance, store as? RecoveryStore ?: reference, hash)
}

class FaultyLosesEntriesConformance : StoreConformance() {
    override fun subject() = faulty { store, _ -> LosesEntriesUnderConcurrency(store) }
}

class FaultyHalfBatchConformance : StoreConformance() {
    override fun subject() = faulty { store, _ -> WritesHalfABatch(store) }
}

class FaultyForgottenNamesConformance : StoreConformance() {
    override fun subject() = faulty { store, _ -> ForgetsWhatABatchNames(store) }
}

class FaultyOldEpochConformance : StoreConformance() {
    override fun subject() = faulty { store, _ -> AcceptsAnEpochWithoutStoring(store, StoreError.EpochOlder) }
}

class FaultyLaterEpochConformance : StoreConformance() {
    override fun subject() = faulty { store, _ -> AcceptsAnEpochWithoutStoring(store, StoreError.EpochNewer) }
}

class FaultyCursorSkipsConformance : StoreConformance() {
    override fun subject() = faulty { store, _ -> CursorSkipsAnEntry(store) }
}

class FaultyEarlyPurgeConformance : StoreConformance() {
    override fun subject() = faulty(purgeDelay = Duration.ofDays(20))
}

class FaultyCutAttachmentConformance : StoreConformance() {
    override fun subject() = faulty { store, _ -> ShowsACutAttachment(store) }
}

/** No compare-and-swap, but claims it. */
class FaultyTwoSwapsConformance : StoreConformance() {
    override fun subject() = faulty(conditional = false)
}

class FaultyOldPointerConformance : RecoveryConformance() {
    override fun subject() = faulty { store, hash -> KeepsTheOldPointer(store, hash) }
}

class FaultyUnseenConformance : RecoveryConformance() {
    override fun subject() = faulty { store, _ -> ForgetsWhatTheWordsSaw(store) }
}

class FaultyCutsNobodyConformance : RecoveryConformance() {
    override fun subject() = faulty { store, _ -> CutsNobodyOff(store) }
}

class FaultyCutsFirstConformance : RecoveryConformance() {
    override fun subject() = faulty { store, _ -> CutsOffFirst(store) }
}
