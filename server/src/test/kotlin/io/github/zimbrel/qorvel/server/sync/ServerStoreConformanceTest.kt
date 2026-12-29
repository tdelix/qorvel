package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.spec.store.Capability
import io.github.zimbrel.qorvel.spec.store.Cursor
import io.github.zimbrel.qorvel.spec.store.KeptSnapshots
import io.github.zimbrel.qorvel.spec.store.Page
import io.github.zimbrel.qorvel.spec.store.RecoveryConformance
import io.github.zimbrel.qorvel.spec.store.RecoveryOutcome
import io.github.zimbrel.qorvel.spec.store.RecoveryStore
import io.github.zimbrel.qorvel.spec.store.Sealed
import io.github.zimbrel.qorvel.spec.store.SnapshotRef
import io.github.zimbrel.qorvel.spec.store.StoreConformance
import io.github.zimbrel.qorvel.spec.store.StoreError
import io.github.zimbrel.qorvel.spec.store.StoreException
import io.github.zimbrel.qorvel.spec.store.Subject
import io.github.zimbrel.qorvel.spec.store.Versioned
import io.github.zimbrel.qorvel.spec.store.SyncStore as ContractStore
import org.junit.Rule

/**
 * The SQLite store of the server, seen through the contract of `spec/store`: the journal, the attachments, the snapshots and their purge,
 * the keyring and the change of recovery code, with a clock the test moves. Every capability is claimed, so every case is played.
 */
private class ServerSubjectStore(private val store: SyncStore, private val vault: String, private val device: String) : ContractStore, RecoveryStore {
    override suspend fun append(entries: List<ByteArray>, blobs: List<String>): Cursor =
        when (val result = store.appendEntries(vault, device, entries, SyncService.DEFAULT_QUOTA_BYTES, blobs)) {
            is AppendResult.Appended -> Cursor(result.cursor)
            AppendResult.EntryExists -> throw StoreException(StoreError.EntryExists)
            AppendResult.EpochOlder -> throw StoreException(StoreError.EpochOlder)
            AppendResult.EpochNewer -> throw StoreException(StoreError.EpochNewer)
            AppendResult.Malformed -> throw StoreException(StoreError.Malformed)
            AppendResult.TooLarge -> throw StoreException(StoreError.TooLarge)
            AppendResult.QuotaExceeded, AppendResult.TokenInvalid -> error("$result")
            AppendResult.BlobMissing -> throw StoreException(StoreError.BlobMissing)
        }

    override suspend fun readSince(after: Cursor?, limit: Int): Page =
        when (val result = store.readEntries(vault, after?.value, limit)) {
            is ReadResult.Read -> result.page.let { page ->
                Page(
                    page.entries,
                    Cursor(page.cursor),
                    page.more,
                    page.snapshot?.let { SnapshotRef(it.attachment, it.header, Cursor(it.covers)) },
                )
            }
            ReadResult.CursorInvalid -> throw StoreException(StoreError.CursorInvalid)
            ReadResult.Malformed -> throw StoreException(StoreError.Malformed)
        }

    override suspend fun putSnapshot(snapshot: SnapshotRef) {
        when (store.putSnapshot(vault, device, snapshot.blob, snapshot.header, snapshot.covers.value, SyncService.DEFAULT_QUOTA_BYTES)) {
            SnapshotResult.Stored -> Unit
            SnapshotResult.Malformed -> throw StoreException(StoreError.Malformed)
            SnapshotResult.CursorInvalid -> throw StoreException(StoreError.CursorInvalid)
            SnapshotResult.BlobMissing -> throw StoreException(StoreError.BlobMissing)
            SnapshotResult.Older -> throw StoreException(StoreError.SnapshotOlder)
            SnapshotResult.EpochOlder -> throw StoreException(StoreError.EpochOlder)
            SnapshotResult.EpochNewer -> throw StoreException(StoreError.EpochNewer)
            SnapshotResult.QuotaExceeded, SnapshotResult.TokenInvalid -> error("refused")
        }
    }

    override suspend fun snapshots(): KeptSnapshots = store.readSnapshots(vault).let { kept ->
        KeptSnapshots(kept.snapshots.map { SnapshotRef(it.attachment, it.header, Cursor(it.covers)) }, kept.isWhole)
    }

    override suspend fun putBlob(id: String, size: Long, chunks: Sequence<ByteArray>, forEntry: Boolean) {
        if (store.blobRefusal(size) == BlobResult.TooLarge) throw StoreException(StoreError.TooLarge)
        // What the route does: the whole body is read first, and a body of another length than announced is dropped.
        val out = java.io.ByteArrayOutputStream()
        chunks.forEach { out.write(it) }
        if (out.size().toLong() != size) throw StoreException(StoreError.Malformed)
        when (store.putBlob(vault, id, out.toByteArray(), SyncService.DEFAULT_QUOTA_BYTES, isPending = forEntry)) {
            BlobResult.Stored -> Unit
            BlobResult.Exists -> throw StoreException(StoreError.BlobExists)
            BlobResult.TooLarge -> throw StoreException(StoreError.TooLarge)
            BlobResult.QuotaExceeded -> error("quota")
            BlobResult.Incomplete -> error("incomplete")
            BlobResult.TokenInvalid -> error("no device was given")
        }
    }

    override suspend fun getBlob(id: String): ByteArray? = store.getBlob(vault, id)

    override suspend fun swapKeyring(expected: Long, next: ByteArray): Boolean =
        when (store.swapKeyring(vault, expected, next, anyKept = false, maxBytes = SyncService.DEFAULT_QUOTA_BYTES)) {
            is SwapResult.Swapped -> true
            SwapResult.Changed -> false
            SwapResult.Malformed -> throw StoreException(StoreError.Malformed)
            SwapResult.QuotaExceeded, SwapResult.Forbidden -> error("refused")
        }

    override suspend fun keyring(): Versioned<ByteArray> = checkNotNull(store.keyringInForce(vault)).let { Versioned(it.version, it.bytes) }

    override suspend fun keyringVersion(version: Long): ByteArray? = store.keyringVersion(vault, version)

    // One keyring per version: the swap is conditional, a fork cannot be written.
    override suspend fun keyringBranches(version: Long): List<ByteArray> = listOfNotNull(store.keyringVersion(vault, version))

    override suspend fun findVault(recoveryHash: ByteArray): String? = store.findVault(recoveryHash)

    override suspend fun changeRecovery(expected: Long, keyring: ByteArray, newRecoveryHash: ByteArray): RecoveryOutcome =
        when (store.changeRecovery(vault, expected, keyring, newRecoveryHash)) {
            ChangeRecoveryResult.Changed -> RecoveryOutcome.Changed
            ChangeRecoveryResult.KeyringChanged, ChangeRecoveryResult.Malformed, ChangeRecoveryResult.QuotaExceeded ->
                RecoveryOutcome.KeyringChanged
            ChangeRecoveryResult.Refused -> RecoveryOutcome.Refused
        }

    override suspend fun swapByWords(expected: Long, inForce: ByteArray, next: ByteArray): Boolean =
        when (store.swapKeyring(vault, expected, next, anyKept = true, maxBytes = SyncService.DEFAULT_QUOTA_BYTES, inForceHash = inForce)) {
            is SwapResult.Swapped -> true
            SwapResult.Changed -> false
            SwapResult.Malformed -> throw StoreException(StoreError.Malformed)
            SwapResult.QuotaExceeded, SwapResult.Forbidden -> error("refused")
        }

    override suspend fun wordsVersion(): Long? = store.wordsVersion(vault)

    override suspend fun keepOnly(kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?): ByteArray? =
        when (val result = store.keepOnly(vault, kept, version, hash, noise)) {
            is KeepResult.Kept -> result.hash
            KeepResult.Changed -> null
            KeepResult.Refused -> error("refused")
        }

    override suspend fun admit(device: String) = check(store.addDevice(vault, device, Sealed.hash()) == AddDeviceResult.ADDED)

    override suspend fun isAdmitted(device: String): Boolean = store.deviceActive(vault, device)
}

private fun serverSubject(database: SyncDatabase): Subject {
    val clock = ManualClock()
    val store = SyncStore(database.database, clock)
    val vault = Sealed.id()
    val first = Sealed.keyring(vault, 1)
    val recoveryHash = Sealed.hash()
    val device = Sealed.id()
    check(store.createVault(vault, device, recoveryHash, first, 1, Sealed.hash()) == CreateResult.Created)
    val adapter = ServerSubjectStore(store, vault, device)
    return Subject(adapter, vault, first, Capability.entries.toSet(), clock::advance, recovery = adapter, recoveryHash = recoveryHash)
}

class ServerStoreConformanceTest : StoreConformance() {
    @get:Rule
    val tempDirectory = TempDirectories()

    override fun subject() = serverSubject(tempDirectory.database())
}

class ServerRecoveryConformanceTest : RecoveryConformance() {
    @get:Rule
    val tempDirectory = TempDirectories()

    override fun subject() = serverSubject(tempDirectory.database())
}
