package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.JournalPage
import io.github.zimbrel.qorvel.core.sync.JournalStorage
import io.github.zimbrel.qorvel.core.sync.StorageContact
import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.core.sync.StoredKeyring
import io.github.zimbrel.qorvel.core.sync.StoredSnapshot
import io.github.zimbrel.qorvel.core.sync.StoredSnapshots
import io.github.zimbrel.qorvel.spec.store.Cursor
import io.github.zimbrel.qorvel.spec.store.SnapshotRef
import io.github.zimbrel.qorvel.spec.store.StoreError
import io.github.zimbrel.qorvel.spec.store.StoreException
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The Docker storage at [baseUrl], as the engine of the app asks for its journal. As [HttpSyncStore], it does nothing by itself. */
class HttpJournalStorage(client: HttpClient, baseUrl: String, vault: String, deviceToken: String, clock: Clock = Clock.System, time: AnswerTime = AnswerTime(), private val pace: StoragePace = StoragePace()) : JournalStorage {
    override val id = baseUrl.trimEnd('/') + "/" + vault

    @Volatile
    override var lastContact: StorageContact? = null
        private set

    private val store = HttpSyncStore(client, baseUrl, vault, deviceToken, onServerDate = { lastContact = StorageContact(it, clock.now()) }, time = time, pace = pace)

    override suspend fun append(entries: List<ByteArray>): Unit = told { store.append(entries) }

    override suspend fun readSince(position: String?, limit: Int): JournalPage {
        val page = told { store.readSince(position?.let(::Cursor), limit) }
        return JournalPage(page.entries, page.cursor.value, page.more, page.snapshot?.let { StoredSnapshot(it.header, it.covers.value) })
    }

    override suspend fun snapshots(): StoredSnapshots = told {
        store.snapshots().let { kept -> StoredSnapshots(kept.all.map { StoredSnapshot(it.header, it.covers.value) }, kept.isWhole) }
    }

    override suspend fun readAttachment(id: String): ByteArray? = told { store.getBlob(id) }

    override suspend fun publishSnapshot(snapshot: StoredSnapshot, id: String, attachment: ByteArray): Boolean = told {
        store.putState(id, attachment)
        try {
            store.putSnapshot(SnapshotRef(id, snapshot.header, Cursor(snapshot.position)))
            true
        } catch (e: StoreException) {
            if (e.error != StoreError.SnapshotOlder) throw e
            false
        }
    }

    override suspend fun keyring(): StoredKeyring = told { store.keyring().let { StoredKeyring(it.version, it.value) } }

    override suspend fun keyringsOf(version: Long): List<ByteArray> = told { store.keyringBranches(version) }

    override suspend fun replaceKeyring(expected: Long, next: ByteArray): Boolean = told { store.swapKeyring(expected, next) }

    override suspend fun dropDevice(id: String): Unit = told { store.dropDevice(id) }

    override fun changes(mayConnect: suspend () -> Unit): Flow<Unit> = store.changes(mayConnect).map { }

    override fun askAgain() = pace.askAgain()

    override val answersAgain: Flow<Unit> get() = pace.answersAgain

    /** The refusals of [ask] in the words of the engine. */
    private suspend fun <T> told(ask: suspend () -> T): T = try {
        ask()
    } catch (e: StoreException) {
        throw StorageException(isPositionUnknown = e.error == StoreError.CursorInvalid, cause = e)
    } catch (e: SyncHttpException) {
        throw StorageException(
            retryAfter = e.retryAfterSeconds?.seconds, cause = e, isFull = e.code == "quota_exceeded",
            // A proxy on the way may well answer the same status: the code is that of the storage.
            isTokenRefused = e.status == HttpStatusCode.Unauthorized.value && e.code == "token_invalid",
        )
    }
}
