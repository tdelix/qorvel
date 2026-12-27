package io.github.zimbrel.qorvel.core.sync

import kotlinx.io.Sink

/** Where the attachments are kept, beside the journal that cites them. A call is one request, and nothing goes on once it returned. */
interface AttachmentStorage {
    /** Keeps [sealed] under [id], 32 hexadecimal digits: whole, or not at all when it throws. The same bytes under the same [id] again change nothing. */
    suspend fun put(id: String, sealed: ByteArray)

    /** Writes to [to] what is kept under [id], as it comes, and leaves what goes past [most] bytes. False when there is nothing; when it throws, [to] has a part of it. */
    suspend fun read(id: String, to: Sink, most: Long): Boolean
}
