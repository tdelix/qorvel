package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.spec.store.Capability
import io.github.zimbrel.qorvel.spec.store.Cursor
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

/**
 * The SQLite store of the server, seen through the contract of `spec/store`, for what it does so far: it keeps and serves the keyring
 * versions, changes the recovery code and keeps the journal. The attachments, the snapshots and the swap of keyring are the routes of the
 * stories that follow, and their cases are skipped until then (the capability is not claimed).
 */
private class ServerSubjectStore(private val store: SyncStore, private val vault: String) : ContractStore, RecoveryStore {
    private fun todo(): Nothing = throw UnsupportedOperationException("not yet implemented by the server")

    override suspend fun append(entries: List<ByteArray>): Cursor =
        when (val result = store.appendEntries(vault, entries, SyncService.DEFAULT_QUOTA_BYTES)) {
            is AppendResult.Appended -> Cursor(result.cursor.toString())
            AppendResult.EntryExists -> throw StoreException(StoreError.EntryExists)
            AppendResult.Malformed -> throw StoreException(StoreError.Malformed)
            AppendResult.TooLarge -> throw StoreException(StoreError.TooLarge)
            AppendResult.QuotaExceeded -> error("quota")
        }

    override suspend fun readSince(after: Cursor?, limit: Int): Page =
        when (val result = store.readEntries(vault, after?.value, limit)) {
            is ReadResult.Read -> result.page.let { page ->
                Page(
                    page.entries,
                    Cursor(page.cursor.toString()),
                    page.more,
                    page.snapshot?.let { SnapshotRef(it.attachment, it.header, Cursor(it.covers.toString())) },
                )
            }
            ReadResult.CursorInvalid -> throw StoreException(StoreError.CursorInvalid)
            ReadResult.Malformed -> throw StoreException(StoreError.Malformed)
        }

    override suspend fun putSnapshot(snapshot: SnapshotRef) = todo()
    override suspend fun putBlob(id: String, size: Long, chunks: Sequence<ByteArray>) = todo()
    override suspend fun getBlob(id: String): ByteArray? = todo()
    override suspend fun swapKeyring(expected: Long, next: ByteArray): Boolean = todo()

    override suspend fun keyring(): Versioned<ByteArray> = checkNotNull(store.keyringInForce(vault)).let { Versioned(it.version, it.bytes) }

    override suspend fun keyringVersion(version: Long): ByteArray? = store.keyringVersion(vault, version)

    override suspend fun keyringBranches(version: Long): List<ByteArray> = listOfNotNull(store.keyringVersion(vault, version))

    override suspend fun findVault(recoveryHash: ByteArray): String? = store.findVault(recoveryHash)

    override suspend fun changeRecovery(expected: Long, keyring: ByteArray, newRecoveryHash: ByteArray): RecoveryOutcome =
        when (store.changeRecovery(vault, expected, keyring, newRecoveryHash)) {
            ChangeRecoveryResult.Changed -> RecoveryOutcome.Changed
            ChangeRecoveryResult.KeyringChanged, ChangeRecoveryResult.Malformed, ChangeRecoveryResult.QuotaExceeded ->
                RecoveryOutcome.KeyringChanged
            ChangeRecoveryResult.Refused -> RecoveryOutcome.Refused
        }
}

private fun serverSubject(): Subject {
    val database = SyncDatabase.open(tempDirectory())
    val store = SyncStore(database.database)
    val vault = Sealed.id()
    val first = Sealed.keyring(vault, 1)
    val recoveryHash = Sealed.hash()
    check(store.createVault(vault, Sealed.id(), recoveryHash, first, 1, Sealed.hash()) == CreateResult.Created)
    val adapter = ServerSubjectStore(store, vault)
    return Subject(adapter, vault, first, setOf(Capability.KeyringRead, Capability.Journal), recovery = adapter, recoveryHash = recoveryHash)
}

class ServerStoreConformanceTest : StoreConformance() {
    override fun subject() = serverSubject()
}

class ServerRecoveryConformanceTest : RecoveryConformance() {
    override fun subject() = serverSubject()
}
