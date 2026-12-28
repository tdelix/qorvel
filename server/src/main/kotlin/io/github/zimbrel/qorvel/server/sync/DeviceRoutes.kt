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
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

@Serializable
private class AddDeviceRequest(val device: String)

@Serializable
private class KeepDevicesRequest(val kept: List<String>, val version: Long, val hash: String, val noise: String? = null)

/** A device token for a new device, and the end of all those that are not kept, with the recovery token; the revocation of a device token, with a device token. */
internal fun Route.deviceRoutes(service: SyncService) {
    post("/vaults/{vault}/devices") { call.addDevice(service) }
    delete("/vaults/{vault}/devices/{device}") { call.revokeDevice(service) }
    // Not below `devices`: an older server is to answer 404 before it does anything.
    put("/vaults/{vault}/kept-devices") { call.keepDevices(service) }
}

/** What the body holds, or null once it was answered that it holds something else. */
private suspend fun <T : Any> RoutingCall.bodyOf(serializer: KSerializer<T>): T? {
    val text = if ((request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: 0L) > MAX_BODY) null else receiveBoundedText(MAX_BODY)
    if (text == null) {
        fail(HttpStatusCode.PayloadTooLarge, "too_large")
        return null
    }
    return try {
        json.decodeFromString(serializer, text)
    } catch (_: IllegalArgumentException) {
        // What the decoder throws is one.
        fail(HttpStatusCode.BadRequest, "malformed")
        null
    }
}

/** Whether the words that [caller] showed are still those of its vault: asked in the transaction of what they allow. */
private fun SyncService.isInForce(caller: Caller.Recovery): Boolean = store.recoveryHashOf(caller.vault)?.let(::callerKey) == caller.key

private suspend fun RoutingCall.addDevice(service: SyncService) {
    val caller = authenticate(service) ?: return
    if (caller !is Caller.Recovery || caller.vault != parameters["vault"]) return forbidden()
    val body = bodyOf(AddDeviceRequest.serializer()) ?: return
    if (!isId(body.device) || body.device == RECOVERY_DEVICE_ID) return fail(HttpStatusCode.BadRequest, "malformed")
    val token = newToken(service.random)
    val added = withContext(Dispatchers.IO) {
        service.store.addDevice(caller.vault, body.device, sha256(token)) { service.isInForce(caller) }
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

/** Everyone but those of the household that the 24 words keep loses its token at once, and so does whoever waits for one in a mailbox. */
private suspend fun RoutingCall.keepDevices(service: SyncService) {
    val caller = authenticate(service) ?: return
    if (caller !is Caller.Recovery || caller.vault != parameters["vault"]) return forbidden()
    val body = bodyOf(KeepDevicesRequest.serializer()) ?: return
    val hash = hashIn(body.hash)
    val noise = body.noise?.let { hashIn(it) ?: return fail(HttpStatusCode.BadRequest, "malformed") }
    if (hash == null || body.version !in 1..MAX_VERSION || body.kept.size > MAX_KEPT || !body.kept.all(::isId)) return fail(HttpStatusCode.BadRequest, "malformed")
    val result = withContext(Dispatchers.IO) {
        service.store.keepOnly(caller.vault, body.kept.toSet(), body.version, hash, noise) { service.isInForce(caller) }.also {
            if (it is KeepResult.Kept) {
                service.mailboxes.closeAll(caller.vault)
                service.forgetRevoked(caller.vault)
            }
        }
    }
    when (result) {
        is KeepResult.Kept -> {
            response.header(HttpHeaders.ETag, "\"${result.version}\"")
            response.header(KEYRING_HASH, encodeBase64Url(result.hash))
            respond(HttpStatusCode.NoContent)
        }
        KeepResult.Changed -> fail(HttpStatusCode.PreconditionFailed, "keyring_changed")
        KeepResult.Refused -> fail(HttpStatusCode.Unauthorized, "token_invalid")
    }
}

private fun hashIn(text: String): ByteArray? = decodeBase64Url(text)?.takeIf { it.size == 32 }

private const val MAX_VERSION = 4_294_967_295L

/** As many devices as a keyring names, and the one that joins. */
private const val MAX_KEPT = KeyringHeader.MAX_ENVELOPES
