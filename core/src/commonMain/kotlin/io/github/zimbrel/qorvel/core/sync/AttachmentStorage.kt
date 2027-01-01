package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.net.NetException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.io.Sink

/** Where the attachments are kept, beside the journal that cites them. A call is one request, and nothing goes on once it returned. */
interface AttachmentStorage {
    /** Keeps [sealed] under [id], 32 hexadecimal digits: whole, or not at all when it throws. The same bytes under the same [id] again change nothing. */
    suspend fun put(id: String, sealed: ByteArray)

    /** Writes to [to] what is kept under [id], as it comes, and leaves what goes past [most] bytes. False when there is nothing; when it throws, [to] has a part of it. */
    suspend fun read(id: String, to: Sink, most: Long): Boolean

    /** The keyring in force, sealed, as [JournalStorage.keyring]: what is put is under its key. */
    suspend fun keyring(): ByteArray
}

/** These, asked for nothing while the app is not [inFront], whoever asks: a request under way as it is left is cut. Both fail with a [NetException.Behind], as those to a provider do. */
fun AttachmentStorage.whileInFront(inFront: Flow<Boolean>): AttachmentStorage = AttachmentsInFront(this, inFront)

private class AttachmentsInFront(private val storage: AttachmentStorage, private val inFront: Flow<Boolean>) : AttachmentStorage {
    override suspend fun put(id: String, sealed: ByteArray) = asking { storage.put(id, sealed) }

    override suspend fun read(id: String, to: Sink, most: Long): Boolean = asking { storage.read(id, to, most) }

    override suspend fun keyring(): ByteArray = asking { storage.keyring() }

    private suspend fun <T> asking(request: suspend () -> T): T {
        if (!inFront.first()) throw NetException.Behind()
        return supervisorScope {
            var isLeft = false
            val asking = async { request() }
            val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                inFront.first { !it }
                isLeft = true
                asking.cancel()
            }
            try {
                asking.await()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                throw if (isLeft) NetException.Behind() else e
            } finally {
                watch.cancel()
            }
        }
    }
}
