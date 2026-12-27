package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
private class SnapshotRequest(val blob: String, val header: String, val covers: String)

@Serializable
private class SnapshotsResponse(val snapshots: List<SnapshotResponse>, val whole: Boolean)

/** Publishes a snapshot whose attachment is already stored, and gives those that are kept. */
internal fun Route.snapshotRoutes(service: SyncService) {
    get("/vaults/{vault}/snapshots") { call.readSnapshots(service) }
    post("/vaults/{vault}/snapshots") { call.publishSnapshot(service) }
}

private suspend fun RoutingCall.readSnapshots(service: SyncService) {
    val caller = authenticate(service) ?: return
    if (caller !is Caller.Device || caller.vault != parameters["vault"]) return forbidden()
    holding(service, StorageLimits.SNAPSHOTS * StorageLimits.HEADER_BYTES.toLong() * COPIES) {
        val kept = withContext(Dispatchers.IO) { service.store.readSnapshots(caller.vault) }
        val body = SnapshotsResponse(kept.snapshots.map(::SnapshotResponse), kept.isWhole)
        respondText(json.encodeToString(SnapshotsResponse.serializer(), body), ContentType.Application.Json)
    }
}

private suspend fun RoutingCall.publishSnapshot(service: SyncService) {
    val caller = authenticate(service) ?: return
    if (caller !is Caller.Device || caller.vault != parameters["vault"]) return forbidden()
    if ((request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: 0L) > MAX_BODY) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val body = try {
        json.decodeFromString(SnapshotRequest.serializer(), (receiveBoundedText(MAX_BODY) ?: return fail(HttpStatusCode.PayloadTooLarge, "too_large")))
    } catch (e: SerializationException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    } catch (e: IllegalArgumentException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    }
    val header = decodeBase64Url(body.header)
    if (!isId(body.blob) || header == null) return fail(HttpStatusCode.BadRequest, "malformed")
    val result = withContext(Dispatchers.IO) { service.store.putSnapshot(caller.vault, caller.device, body.blob, header, body.covers, service.quotaBytes) }
    when (result) {
        SnapshotResult.Stored -> {
            service.changes.publish(caller.vault, ChangeEvent.SNAPSHOT)
            respond(HttpStatusCode.NoContent)
        }
        SnapshotResult.TokenInvalid -> fail(HttpStatusCode.Unauthorized, "token_invalid")
        SnapshotResult.Malformed -> fail(HttpStatusCode.BadRequest, "malformed")
        SnapshotResult.CursorInvalid -> fail(HttpStatusCode.BadRequest, "cursor_invalid")
        SnapshotResult.BlobMissing -> fail(HttpStatusCode.Conflict, "blob_missing")
        SnapshotResult.Older -> fail(HttpStatusCode.Conflict, "snapshot_older")
        SnapshotResult.EpochOlder -> fail(HttpStatusCode.Conflict, "epoch_older")
        SnapshotResult.EpochNewer -> fail(HttpStatusCode.Conflict, "epoch_newer")
        SnapshotResult.QuotaExceeded -> fail(HttpStatusCode.PayloadTooLarge, "quota_exceeded")
    }
}
