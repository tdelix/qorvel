package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
private class ChangeRecoveryRequest(val keyring: String, val recoveryTokenHash: String)

internal val IF_MATCH = Regex("^\"([1-9][0-9]{0,9})\"$")

/** `GET /recovery` finds the vault of a recovery token; `PUT /vaults/{vault}/recovery` changes the code. */
internal fun Route.recoveryRoutes(service: SyncService) {
    get("/recovery") { call.findVault(service) }
    put("/vaults/{vault}/recovery") { call.changeRecovery(service) }
}

private suspend fun RoutingCall.findVault(service: SyncService) {
    // Only a recovery token: a device token is unknown here.
    val caller = authenticate(service, devices = false) ?: return
    respondText(json.encodeToString(VaultResponse.serializer(), VaultResponse(caller.vault)), ContentType.Application.Json)
}

private suspend fun RoutingCall.changeRecovery(service: SyncService) {
    val caller = authenticate(service) ?: return
    // The current recovery token of this vault, nothing else: a device token, or the token of another vault, has no right to it.
    if (caller !is Caller.Recovery || caller.vault != parameters["vault"]) return forbidden()
    val ifMatch = request.header(HttpHeaders.IfMatch) ?: return fail(HttpStatusCode.PreconditionRequired, "if_match_required")
    val expected = IF_MATCH.matchEntire(ifMatch)?.groupValues?.get(1)?.toLongOrNull() ?: return fail(HttpStatusCode.BadRequest, "malformed")
    if ((request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: 0L) > MAX_BODY) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val body = try {
        json.decodeFromString(ChangeRecoveryRequest.serializer(), (receiveBoundedText(MAX_BODY) ?: return fail(HttpStatusCode.PayloadTooLarge, "too_large")))
    } catch (e: SerializationException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    } catch (e: IllegalArgumentException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    }
    val keyring = decodeBase64Url(body.keyring)
    val newHash = decodeBase64Url(body.recoveryTokenHash)
    if (keyring == null || newHash == null || newHash.size != 32) return fail(HttpStatusCode.BadRequest, "malformed")
    if (keyring.size > MAX_BODY) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val result = withContext(Dispatchers.IO) {
        service.store.changeRecovery(caller.vault, expected, keyring, newHash, service.quotaBytes)
            .also { if (it == ChangeRecoveryResult.Changed) service.forgetRevoked(caller.vault) }
    }
    when (result) {
        ChangeRecoveryResult.Changed -> {
            service.changes.publish(caller.vault, ChangeEvent.KEYRING)
            response.header(HttpHeaders.ETag, "\"${expected + 1}\"")
            respond(HttpStatusCode.NoContent)
        }
        ChangeRecoveryResult.KeyringChanged -> fail(HttpStatusCode.PreconditionFailed, "keyring_changed")
        ChangeRecoveryResult.Malformed -> fail(HttpStatusCode.BadRequest, "malformed")
        ChangeRecoveryResult.Refused -> fail(HttpStatusCode.Conflict, "recovery_refused")
        ChangeRecoveryResult.QuotaExceeded -> fail(HttpStatusCode.PayloadTooLarge, "quota_exceeded")
    }
}
