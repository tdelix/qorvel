package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.AttachmentStorage
import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.spec.store.StoreException
import io.github.zimbrel.qorvel.spec.store.putBlob
import kotlinx.io.Sink
import kotlin.time.Duration.Companion.seconds

/** The attachments of the vault that [store] is of. As [HttpSyncStore], it does nothing by itself: a call is a request. */
class HttpAttachmentStorage(private val store: HttpSyncStore) : AttachmentStorage {

    /** @throws StorageException when the storage refuses, being full for instance; nothing was kept then. The failure of the network itself comes as it is. */
    override suspend fun put(id: String, sealed: ByteArray): Unit = told { store.putBlob(id, sealed) }

    /** @throws StorageException as [put]. */
    override suspend fun read(id: String, to: Sink, most: Long): Boolean = told { store.readBlob(id, to, most) }

    /** @throws StorageException as [put]. */
    override suspend fun keyring(): ByteArray = told { store.keyring().value }

    private suspend fun <T> told(ask: suspend () -> T): T = try {
        ask()
    } catch (e: StoreException) {
        throw StorageException(cause = e)
    } catch (e: SyncHttpException) {
        throw StorageException(retryAfter = e.retryAfterSeconds?.seconds, cause = e)
    }
}
