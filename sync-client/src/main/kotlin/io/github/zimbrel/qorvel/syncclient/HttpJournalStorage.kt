package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.JournalPage
import io.github.zimbrel.qorvel.core.sync.JournalStorage
import io.github.zimbrel.qorvel.core.sync.StorageContact
import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.spec.store.Cursor
import io.github.zimbrel.qorvel.spec.store.StoreError
import io.github.zimbrel.qorvel.spec.store.StoreException
import io.ktor.client.HttpClient
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinInstant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The Docker storage at [baseUrl], as the engine of the app asks for its journal. As [HttpSyncStore], it does nothing by itself. */
class HttpJournalStorage(client: HttpClient, baseUrl: String, vault: String, deviceToken: String, clock: Clock = Clock.System) : JournalStorage {
    override val id = baseUrl.trimEnd('/') + "/" + vault

    @Volatile
    override var lastContact: StorageContact? = null
        private set

    private val store = HttpSyncStore(client, baseUrl, vault, deviceToken, onServerDate = { lastContact = StorageContact(it.toKotlinInstant(), clock.now()) })

    override suspend fun append(entries: List<ByteArray>): Unit = told { store.append(entries) }

    override suspend fun readSince(position: String?, limit: Int): JournalPage {
        val page = told { store.readSince(position?.let(::Cursor), limit) }
        // It stands for entries that may be gone, and nothing reads one yet: going on would leave out without a word what they said.
        if (page.snapshot != null) throw StorageException()
        return JournalPage(page.entries, page.cursor.value, page.more)
    }

    override suspend fun keyringVersion(): Long = told { store.keyring().version }

    override fun changes(): Flow<Unit> = store.changes().map { }

    /** The refusals of [ask] in the words of the engine. */
    private suspend fun <T> told(ask: suspend () -> T): T = try {
        ask()
    } catch (e: StoreException) {
        throw StorageException(isPositionUnknown = e.error == StoreError.CursorInvalid, cause = e)
    } catch (e: SyncHttpException) {
        throw StorageException(retryAfter = e.retryAfterSeconds?.seconds, cause = e)
    }
}
