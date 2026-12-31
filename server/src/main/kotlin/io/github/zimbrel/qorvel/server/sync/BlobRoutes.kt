package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.request.header
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readFully
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

/** Reads an attachment; stores one once, whole or not at all; deletes one that nothing needs any more. */
internal fun Route.blobRoutes(service: SyncService) {
    get("/vaults/{vault}/blobs/{blob}") { call.readBlob(service) }
    put("/vaults/{vault}/blobs/{blob}") { call.storeBlob(service) }
    delete("/vaults/{vault}/blobs/{blob}") { call.removeBlob(service) }
}

private suspend fun RoutingCall.deviceOfVault(service: SyncService): Caller.Device? {
    val caller = authenticate(service) ?: return null
    if (caller !is Caller.Device || caller.vault != parameters["vault"]) {
        forbidden()
        return null
    }
    return caller
}

private suspend fun RoutingCall.readBlob(service: SyncService) {
    val vault = deviceOfVault(service)?.vault ?: return
    val id = parameters["blob"].orEmpty()
    if (!isId(id)) return fail(HttpStatusCode.BadRequest, "malformed")
    val head = withContext(Dispatchers.IO) { service.store.blobHead(vault, id) } ?: return fail(HttpStatusCode.NotFound, "not_found")
    // What a read holds does not depend on what it reads: a chunk and the copy of it in the channel, however slow the client.
    holding(service, STREAM_BYTES) {
        respond(object : OutgoingContent.WriteChannelContent() {
            override val contentLength = head.size
            override val contentType = ContentType.Application.OctetStream

            override suspend fun writeTo(channel: ByteWriteChannel) {
                for (part in 0 until head.parts) {
                    // The attachment was deleted since: the answer stops short of its length, which no client takes for the whole.
                    val bytes = withContext(Dispatchers.IO) { service.store.blobChunk(vault, id, head, part) } ?: throw StoppedAnswerException("The attachment was deleted while it was read")
                    service.receiving(bytes.size.toLong()) {
                        channel.writeFully(bytes)
                        channel.flush()
                    } ?: throw StoppedAnswerException("The client reads too slowly")
                }
            }
        })
    }
}

/** The answer stops here, short of its length: the attachment was deleted while it was read, or the client reads too slowly. Quiet, as a client that went away is. */
private class StoppedAnswerException(why: String) : CancellationException(why)

private suspend fun RoutingCall.removeBlob(service: SyncService) {
    val vault = deviceOfVault(service)?.vault ?: return
    val id = parameters["blob"].orEmpty()
    if (!isId(id)) return fail(HttpStatusCode.BadRequest, "malformed")
    if (!withContext(Dispatchers.IO) { service.store.deleteBlob(vault, id) }) return fail(HttpStatusCode.Conflict, "blob_in_use")
    respond(HttpStatusCode.NoContent)
}

private suspend fun RoutingCall.storeBlob(service: SyncService) {
    val caller = deviceOfVault(service) ?: return
    val id = parameters["blob"].orEmpty()
    val use = request.queryParameters["for"]
    if (!isId(id) || use !in listOf(null, "snapshot", "entry")) return fail(HttpStatusCode.BadRequest, "malformed")
    val isState = use == "snapshot"
    val isPending = use == "entry"
    val length = request.header(HttpHeaders.ContentLength)?.toLongOrNull()?.takeIf { it >= 0 } ?: return fail(HttpStatusCode.BadRequest, "malformed")
    // Refused on what the request announces, before reading a byte of it.
    if (service.store.blobRefusal(length) == BlobResult.TooLarge) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    if (service.isDiskFull(length + withContext(Dispatchers.IO) { service.store.uploadsBytes() })) return fail(HttpStatusCode.InsufficientStorage, "storage_full")
    holding(service, STREAM_BYTES) { receiveBlob(service, caller, id, length, isState, isPending) }
}

/** Receives the attachment chunk by chunk, each one kept as it comes: what is held does not depend on its size, and no transaction waits for the client. */
private suspend fun RoutingCall.receiveBlob(service: SyncService, caller: Caller.Device, id: String, length: Long, isState: Boolean, isPending: Boolean) {
    val vault = caller.vault
    val token = when (val begun = withContext(Dispatchers.IO) { service.store.beginBlob(vault, id, length, service.quotaBytes, isState, caller.device) }) {
        is BlobBegin.Begun -> begun.token
        BlobBegin.QuotaExceeded -> return fail(HttpStatusCode.PayloadTooLarge, "quota_exceeded")
        BlobBegin.TokenInvalid -> return fail(HttpStatusCode.Unauthorized, "token_invalid")
        BlobBegin.Busy -> {
            response.header(HttpHeaders.RetryAfter, "5")
            return fail(HttpStatusCode.TooManyRequests, "rate_limited")
        }
    }
    var committed = false
    var isReplaced = false
    try {
        try {
            service.receiving(length) {
                val body = receiveChannel()
                var part = 0
                var left = length
                while (left > 0) {
                    val chunk = ByteArray(minOf(left, CHUNK_BYTES.toLong()).toInt())
                    body.readFully(chunk)
                    // The sending is no longer under way (another took its place): nothing more is kept.
                    if (!withContext(Dispatchers.IO) { service.store.stageBlobChunk(vault, id, token, part++, chunk) }) {
                        isReplaced = true
                        break
                    }
                    left -= chunk.size
                }
                Unit
            }
        } catch (e: IOException) {
            // Cut before the last byte: nothing was stored, the client sends again.
            null
        } ?: return fail(HttpStatusCode.BadRequest, "malformed")
        if (isReplaced) return fail(HttpStatusCode.BadRequest, "malformed")
        val result = withContext(Dispatchers.IO) { service.store.commitBlob(vault, id, token, length, service.quotaBytes, isState, isPending, caller.device) }
        committed = true
        when (result) {
            BlobResult.Stored -> respond(HttpStatusCode.Created)
            BlobResult.TokenInvalid -> fail(HttpStatusCode.Unauthorized, "token_invalid")
            BlobResult.Exists -> fail(HttpStatusCode.Conflict, "blob_exists")
            BlobResult.Incomplete -> fail(HttpStatusCode.BadRequest, "malformed")
            BlobResult.TooLarge -> fail(HttpStatusCode.PayloadTooLarge, "too_large")
            BlobResult.QuotaExceeded -> fail(HttpStatusCode.PayloadTooLarge, "quota_exceeded")
        }
    } finally {
        // A client that went away cancels this request: what it sent is thrown away all the same.
        if (!committed) withContext(NonCancellable + Dispatchers.IO) { service.store.abandonBlob(vault, id, token) }
    }
}
