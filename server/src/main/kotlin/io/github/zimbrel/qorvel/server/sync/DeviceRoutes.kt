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
import io.ktor.server.routing.delete
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
private class AddDeviceRequest(val device: String)

/** A device token for a new device, with the recovery token; the revocation of a device token, with a device token. */
internal fun Route.deviceRoutes(service: SyncService) {
    post("/vaults/{vault}/devices") { call.addDevice(service) }
    delete("/vaults/{vault}/devices/{device}") { call.revokeDevice(service) }
}

private suspend fun RoutingCall.addDevice(service: SyncService) {
    val caller = authenticate(service) ?: return
    if (caller !is Caller.Recovery || caller.vault != parameters["vault"]) return forbidden()
    if ((request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: 0L) > MAX_BODY) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val body = try {
        json.decodeFromString(AddDeviceRequest.serializer(), (receiveBoundedText(MAX_BODY) ?: return fail(HttpStatusCode.PayloadTooLarge, "too_large")))
    } catch (e: SerializationException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    } catch (e: IllegalArgumentException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    }
    if (!isId(body.device) || body.device == RECOVERY_DEVICE_ID) return fail(HttpStatusCode.BadRequest, "malformed")
    val token = newToken(service.random)
    val added = withContext(Dispatchers.IO) {
        service.store.addDevice(caller.vault, body.device, sha256(token)) { service.store.recoveryHashOf(caller.vault)?.let(::callerKey) == caller.key }
    }
    when (added) {
        AddDeviceResult.ADDED -> Unit
        AddDeviceResult.EXISTS -> return fail(HttpStatusCode.Conflict, "device_exists")
        AddDeviceResult.REFUSED -> return fail(HttpStatusCode.Unauthorized, "token_invalid")
    }
    response.header(HttpHeaders.CacheControl, "no-store")
    respondText(
        json.encodeToString(DeviceTokenResponse.serializer(), DeviceTokenResponse(encodeBase64Url(token))),
        ContentType.Application.Json,
        HttpStatusCode.Created,
    )
}

private suspend fun RoutingCall.revokeDevice(service: SyncService) {
    val caller = authenticate(service) ?: return
    // Any active device of the vault may ask: the keyring that revokes the device is what says whether it was right to. Not the recovery token.
    if (caller !is Caller.Device || caller.vault != parameters["vault"]) return forbidden()
    val device = parameters["device"].orEmpty()
    if (!isId(device)) return fail(HttpStatusCode.BadRequest, "malformed")
    withContext(Dispatchers.IO) {
        service.store.revokeDevice(caller.vault, device)
        service.forgetRevoked(caller.vault)
    }
    respond(HttpStatusCode.NoContent)
}
