package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** 100 entries of 1 MiB in base64url is 140 MB: a request is held in memory, so it is cut far below. A client sends smaller batches. */
internal const val MAX_APPEND_BODY = 16L * 1_048_576L

/** A batch or a page is held as many times over: its bytes, its text, the texts of its entries, and what these are encoded from or decoded to. */
internal const val COPIES = 5

@Serializable
private class AppendRequest(val entries: List<String>, val blobs: List<String> = emptyList())

@Serializable
private class AppendResponse(val cursor: String)

@Serializable
internal class SnapshotResponse(val blob: String, val header: String, val covers: String) {
    constructor(row: SnapshotRow) : this(row.attachment, encodeBase64Url(row.header), row.covers)
}

@Serializable
private class ReadResponse(val entries: List<String>, val cursor: String, val more: Boolean, val snapshot: SnapshotResponse?)

/** Append to the journal and read it after a cursor, with a device token of the vault. */
internal fun Route.journalRoutes(service: SyncService) {
    get("/vaults/{vault}/entries") { call.readJournal(service) }
    post("/vaults/{vault}/entries") { call.appendJournal(service) }
}

private suspend fun RoutingCall.deviceOfVault(service: SyncService): Caller.Device? {
    val caller = authenticate(service) ?: return null
    if (caller !is Caller.Device || caller.vault != parameters["vault"]) {
        forbidden()
        return null
    }
    return caller
}

private suspend fun RoutingCall.readJournal(service: SyncService) {
    val vault = (deviceOfVault(service) ?: return).vault
    val limitText = request.queryParameters["limit"]
    val limit = if (limitText == null) JournalLimits.DEFAULT_PAGE else limitText.toIntOrNull() ?: return fail(HttpStatusCode.BadRequest, "malformed")
    val after = request.queryParameters["after"]
    if (after != null && after.length > 64) return fail(HttpStatusCode.BadRequest, "cursor_invalid")
    val size = withContext(Dispatchers.IO) { service.store.pageBytes(vault, after, limit) }
    holding(service, size * COPIES) { answerPage(service, vault, after, limit) }
}

private suspend fun RoutingCall.answerPage(service: SyncService, vault: String, after: String?, limit: Int) {
    when (val result = withContext(Dispatchers.IO) { service.store.readEntries(vault, after, limit) }) {
        ReadResult.Malformed -> fail(HttpStatusCode.BadRequest, "malformed")
        ReadResult.CursorInvalid -> fail(HttpStatusCode.BadRequest, "cursor_invalid")
        is ReadResult.Read -> {
            val page = result.page
            val body = ReadResponse(
                page.entries.map(::encodeBase64Url),
                page.cursor,
                page.more,
                page.snapshot?.let(::SnapshotResponse),
            )
            respondText(json.encodeToString(ReadResponse.serializer(), body), ContentType.Application.Json)
        }
    }
}

private suspend fun RoutingCall.appendJournal(service: SyncService) {
    val caller = deviceOfVault(service) ?: return
    // A body sent in chunks does not say how long it is.
    val length = request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: MAX_APPEND_BODY
    if (length > MAX_APPEND_BODY) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    if (service.isDiskFull(length)) return fail(HttpStatusCode.InsufficientStorage, "storage_full")
    holding(service, length * COPIES) { appendBody(service, caller, length) }
}

private suspend fun RoutingCall.appendBody(service: SyncService, caller: Caller.Device, length: Long) {
    var isTooLong = false
    val text = service.receiving(length) { receiveBoundedText(MAX_APPEND_BODY) ?: "".also { isTooLong = true } } ?: return fail(HttpStatusCode.BadRequest, "malformed")
    if (isTooLong) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val body = try {
        json.decodeFromString(AppendRequest.serializer(), text)
    } catch (e: SerializationException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    } catch (e: IllegalArgumentException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    }
    if (body.entries.isEmpty() || body.entries.size > JournalLimits.BATCH) return fail(HttpStatusCode.BadRequest, "malformed")
    val entries = body.entries.map { decodeBase64Url(it) ?: return fail(HttpStatusCode.BadRequest, "malformed") }
    when (val result = withContext(Dispatchers.IO) { service.store.appendEntries(caller.vault, caller.device, entries, service.quotaBytes, body.blobs) }) {
        AppendResult.TokenInvalid -> fail(HttpStatusCode.Unauthorized, "token_invalid")
        AppendResult.Malformed -> fail(HttpStatusCode.BadRequest, "malformed")
        AppendResult.TooLarge -> fail(HttpStatusCode.PayloadTooLarge, "too_large")
        AppendResult.QuotaExceeded -> fail(HttpStatusCode.PayloadTooLarge, "quota_exceeded")
        AppendResult.EntryExists -> fail(HttpStatusCode.Conflict, "entry_exists")
        AppendResult.EpochOlder -> fail(HttpStatusCode.Conflict, "epoch_older")
        AppendResult.EpochNewer -> fail(HttpStatusCode.Conflict, "epoch_newer")
        AppendResult.BlobMissing -> fail(HttpStatusCode.Conflict, "blob_missing")
        is AppendResult.Appended -> {
            service.changes.publish(caller.vault, ChangeEvent.ENTRIES)
            respondText(json.encodeToString(AppendResponse.serializer(), AppendResponse(result.cursor)), ContentType.Application.Json)
        }
    }
}
