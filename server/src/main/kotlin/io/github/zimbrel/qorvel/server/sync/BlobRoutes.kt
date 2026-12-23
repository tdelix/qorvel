package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.utils.io.readFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Reads an attachment; stores one once, whole or not at all; deletes one that nothing needs any more. */
internal fun Route.blobRoutes(service: SyncService) {
    get("/vaults/{vault}/blobs/{blob}") { call.readBlob(service) }
    put("/vaults/{vault}/blobs/{blob}") { call.storeBlob(service) }
    delete("/vaults/{vault}/blobs/{blob}") { call.removeBlob(service) }
}

private suspend fun RoutingCall.deviceOfVault(service: SyncService): String? {
    val caller = authenticate(service) ?: return null
    if (caller !is Caller.Device || caller.vault != parameters["vault"]) {
        forbidden()
        return null
    }
    return caller.vault
}

private suspend fun RoutingCall.readBlob(service: SyncService) {
    val vault = deviceOfVault(service) ?: return
    val id = parameters["blob"].orEmpty()
    if (!isId(id)) return fail(HttpStatusCode.BadRequest, "malformed")
    val size = withContext(Dispatchers.IO) { service.store.blobSize(vault, id) } ?: return fail(HttpStatusCode.NotFound, "not_found")
    holding(service, size) {
        val bytes = withContext(Dispatchers.IO) { service.store.getBlob(vault, id) }
        if (bytes == null) fail(HttpStatusCode.NotFound, "not_found") else respondBytes(bytes, ContentType.Application.OctetStream)
    }
}

private suspend fun RoutingCall.removeBlob(service: SyncService) {
    val vault = deviceOfVault(service) ?: return
    val id = parameters["blob"].orEmpty()
    if (!isId(id)) return fail(HttpStatusCode.BadRequest, "malformed")
    if (!withContext(Dispatchers.IO) { service.store.deleteBlob(vault, id) }) return fail(HttpStatusCode.Conflict, "blob_in_use")
    respond(HttpStatusCode.NoContent)
}

private suspend fun RoutingCall.storeBlob(service: SyncService) {
    val vault = deviceOfVault(service) ?: return
    val id = parameters["blob"].orEmpty()
    val use = request.queryParameters["for"]
    if (!isId(id) || use !in listOf(null, "snapshot")) return fail(HttpStatusCode.BadRequest, "malformed")
    val isState = use != null
    val length = request.header(HttpHeaders.ContentLength)?.toLongOrNull()?.takeIf { it >= 0 } ?: return fail(HttpStatusCode.BadRequest, "malformed")
    // Refused on what the request announces, before reading a byte of it.
    when (withContext(Dispatchers.IO) { service.store.blobRefusal(vault, id, length, service.quotaBytes, isState) }) {
        BlobResult.TooLarge -> return fail(HttpStatusCode.PayloadTooLarge, "too_large")
        BlobResult.QuotaExceeded -> return fail(HttpStatusCode.PayloadTooLarge, "quota_exceeded")
        else -> Unit
    }
    if (service.isDiskFull(length)) return fail(HttpStatusCode.InsufficientStorage, "storage_full")
    // One that is there already is read to be compared.
    val isThere = withContext(Dispatchers.IO) { service.store.blobSize(vault, id) } != null
    holding(service, if (isThere) length * 2 else length) { receiveBlob(service, vault, id, length.toInt(), isState) }
}

private suspend fun RoutingCall.receiveBlob(service: SyncService, vault: String, id: String, length: Int, isState: Boolean) {
    val bytes = try {
        service.receiving(length.toLong()) { ByteArray(length).also { receiveChannel().readFully(it) } }
    } catch (e: IOException) {
        // Cut before the last byte: nothing was stored, the client sends again.
        null
    } ?: return fail(HttpStatusCode.BadRequest, "malformed")
    when (withContext(Dispatchers.IO) { service.store.putBlob(vault, id, bytes, service.quotaBytes, isState) }) {
        BlobResult.Stored -> respond(HttpStatusCode.Created)
        BlobResult.Exists -> fail(HttpStatusCode.Conflict, "blob_exists")
        BlobResult.TooLarge -> fail(HttpStatusCode.PayloadTooLarge, "too_large")
        BlobResult.QuotaExceeded -> fail(HttpStatusCode.PayloadTooLarge, "quota_exceeded")
    }
}
