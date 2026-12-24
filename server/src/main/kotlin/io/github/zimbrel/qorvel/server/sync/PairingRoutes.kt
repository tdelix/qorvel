package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
private class OpenRequest(val mailbox: String)

@Serializable
private class OpenResponse(val expiresIn: Int)

@Serializable
private class ApproveRequest(val device: String, val enrolmentTokenHash: String)

/** The header that carries, with the commitment, the SHA-256 of the token that closes the mailbox. */
internal const val CLOSE_TOKEN_HASH = "X-Close-Token-Hash"

private val BEARER = Regex("^Bearer ([A-Za-z0-9_-]{43})$", RegexOption.IGNORE_CASE)

/**
 * The pairing mailbox. The device that opens, closes and approves holds a device token; the new device has none yet, so the slots and the
 * exchange answer without one, from the identifier alone, with attempts on unknown identifiers limited by address.
 */
internal fun Route.pairingRoutes(service: SyncService) {
    post("/vaults/{vault}/pairing") { call.openMailbox(service) }
    delete("/vaults/{vault}/pairing/{mailbox}") { call.closeMailbox(service) }
    put("/vaults/{vault}/pairing/{mailbox}/approval") { call.approveMailbox(service) }
    get("/pairing/{mailbox}/{slot}") { call.readSlot(service) }
    put("/pairing/{mailbox}/{slot}") { call.fillSlot(service) }
    delete("/pairing/{mailbox}") { call.closeByCommitter(service) }
    post("/pairing/{mailbox}/enrolment") { call.enrol(service) }
}

private suspend fun RoutingCall.openerOfVault(service: SyncService): Caller.Device? {
    val caller = authenticate(service) ?: return null
    if (caller !is Caller.Device || caller.vault != parameters["vault"]) {
        forbidden()
        return null
    }
    return caller
}

private suspend fun RoutingCall.openMailbox(service: SyncService) {
    val caller = openerOfVault(service) ?: return
    if ((request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: 0L) > MAX_BODY) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val body = try {
        json.decodeFromString(OpenRequest.serializer(), (receiveBoundedText(MAX_BODY) ?: return fail(HttpStatusCode.PayloadTooLarge, "too_large")))
    } catch (e: SerializationException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    } catch (e: IllegalArgumentException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    }
    if (!isId(body.mailbox)) return fail(HttpStatusCode.BadRequest, "malformed")
    if (!service.mailboxes.open(caller.vault, caller.device, body.mailbox)) return fail(HttpStatusCode.Conflict, "mailbox_exists")
    respondText(
        json.encodeToString(OpenResponse.serializer(), OpenResponse((Mailboxes.LIFETIME_MILLIS / 1000).toInt())),
        ContentType.Application.Json,
        HttpStatusCode.Created,
    )
}

private suspend fun RoutingCall.closeMailbox(service: SyncService) {
    val caller = openerOfVault(service) ?: return
    val id = parameters["mailbox"].orEmpty()
    if (!isId(id)) return fail(HttpStatusCode.BadRequest, "malformed")
    service.mailboxes.close(caller.vault, id)
    respond(HttpStatusCode.NoContent)
}

private suspend fun RoutingCall.approveMailbox(service: SyncService) {
    val caller = openerOfVault(service) ?: return
    val id = parameters["mailbox"].orEmpty()
    if (!isId(id)) return fail(HttpStatusCode.BadRequest, "malformed")
    if ((request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: 0L) > MAX_BODY) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val body = try {
        json.decodeFromString(ApproveRequest.serializer(), (receiveBoundedText(MAX_BODY) ?: return fail(HttpStatusCode.PayloadTooLarge, "too_large")))
    } catch (e: SerializationException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    } catch (e: IllegalArgumentException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    }
    val hash = decodeBase64Url(body.enrolmentTokenHash)
    if (!isId(body.device) || body.device == RECOVERY_DEVICE_ID || hash == null || hash.size != 32) return fail(HttpStatusCode.BadRequest, "malformed")
    // Told again as the first time, though the new device may have its token since.
    if (service.mailboxes.isApproved(caller.vault, id, caller.device, body.device, hash)) return respond(HttpStatusCode.NoContent)
    // A device that has, or had, a token cannot be enrolled again; the mailbox stays as it was.
    if (withContext(Dispatchers.IO) { service.store.deviceKnown(caller.vault, body.device) }) return fail(HttpStatusCode.Conflict, "device_exists")
    when (service.mailboxes.approve(caller.vault, id, caller.device, body.device, hash)) {
        ApproveResult.Approved -> respond(HttpStatusCode.NoContent)
        ApproveResult.Unknown -> fail(HttpStatusCode.NotFound, "not_found")
        ApproveResult.NotOpener -> forbidden()
        ApproveResult.AlreadyApproved -> fail(HttpStatusCode.Conflict, "already_approved")
    }
}

/** 404 for an identifier that is unknown, expired or not an identifier, told alike; failures are counted by address. */
private suspend fun RoutingCall.unknownMailbox(service: SyncService) {
    service.pairingFailures.recordFailure(clientAddress(service))
    fail(HttpStatusCode.NotFound, "not_found")
}

/** True (after answering 429) when this address, or this mailbox, is over its rate. */
private suspend fun RoutingCall.overRate(service: SyncService, id: String): Boolean {
    val wait = service.pairingFailures.retryAfterSeconds(clientAddress(service))
        ?: service.pairingRate.hit(id)
    if (wait == null) return false
    response.header(HttpHeaders.RetryAfter, wait.toString())
    fail(HttpStatusCode.TooManyRequests, "rate_limited")
    return true
}

private suspend fun RoutingCall.readSlot(service: SyncService) {
    val id = parameters["mailbox"].orEmpty()
    val slot = Slot.of(parameters["slot"].orEmpty())
    if (overRate(service, id)) return
    if (slot == null || !isId(id)) return unknownMailbox(service)
    val bytes = service.mailboxes.read(id, slot) ?: return unknownMailbox(service)
    response.header(HttpHeaders.CacheControl, "no-store")
    if (bytes.isEmpty()) respond(HttpStatusCode.NoContent) else respondBytes(bytes, ContentType.Application.OctetStream)
}

private suspend fun RoutingCall.fillSlot(service: SyncService) {
    val id = parameters["mailbox"].orEmpty()
    val slot = Slot.of(parameters["slot"].orEmpty())
    if (overRate(service, id)) return
    if (slot == null || !isId(id) || !service.mailboxes.exists(id)) return unknownMailbox(service)
    // `response` is the opener's: it shows its device token. The other slots are for a device that has none.
    var caller: Pair<String, String>? = null
    if (slot == Slot.Response) {
        val who = authenticate(service, recovery = false) ?: return
        caller = (who as Caller.Device).let { it.vault to it.device }
    }
    val length = request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: return fail(HttpStatusCode.BadRequest, "malformed")
    if (length > Mailboxes.MAX_SLOT_BYTES) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    if (length == 0L) return fail(HttpStatusCode.BadRequest, "malformed")
    // With `commitment` only: the hash of a token that lets this device give the pairing up (see closeByCommitter).
    val closeHash = request.header(CLOSE_TOKEN_HASH)?.let { text -> decodeBase64Url(text)?.takeIf { it.size == 32 && text.length == 43 } ?: return fail(HttpStatusCode.BadRequest, "malformed") }
    if (closeHash != null && slot != Slot.Commitment) return fail(HttpStatusCode.BadRequest, "malformed")
    val bytes = receive<ByteArray>()
    if (bytes.size.toLong() != length) return fail(HttpStatusCode.BadRequest, "malformed")
    when (service.mailboxes.fill(id, slot, bytes, caller, closeHash)) {
        FillResult.Left -> respond(HttpStatusCode.NoContent)
        FillResult.Unknown -> unknownMailbox(service)
        FillResult.Taken -> fail(HttpStatusCode.Conflict, "slot_taken")
        FillResult.OutOfOrder -> fail(HttpStatusCode.Conflict, "slot_out_of_order")
        FillResult.NotOpener -> {
            service.limiter.recordFailure(clientAddress(service))
            fail(HttpStatusCode.Unauthorized, "token_invalid")
        }
    }
}

private suspend fun RoutingCall.closeByCommitter(service: SyncService) {
    val id = parameters["mailbox"].orEmpty()
    if (overRate(service, id)) return
    val address = clientAddress(service)
    val token = request.header(HttpHeaders.Authorization)?.let { BEARER.matchEntire(it)?.groupValues?.get(1) }?.let(::decodeBase64Url)?.takeIf { it.size == 32 }
    // An unknown or expired mailbox, one without a close token, and a wrong token are told alike.
    if (token == null || !isId(id) || !service.mailboxes.closeByCommitter(id, sha256(token))) {
        service.pairingFailures.recordFailure(address)
        return fail(HttpStatusCode.Unauthorized, "token_invalid")
    }
    respond(HttpStatusCode.NoContent)
}

private suspend fun RoutingCall.enrol(service: SyncService) {
    val id = parameters["mailbox"].orEmpty()
    if (overRate(service, id)) return
    val address = clientAddress(service)
    val token = request.header(HttpHeaders.Authorization)?.let { BEARER.matchEntire(it)?.groupValues?.get(1) }?.let(::decodeBase64Url)?.takeIf { it.size == 32 }
    if (!isId(id) || !service.mailboxes.exists(id)) {
        service.pairingFailures.recordFailure(address)
        return fail(HttpStatusCode.Unauthorized, "token_invalid")
    }
    // Whatever the token says, a mailbox not approved yet answers the same.
    when (val result = service.mailboxes.enrol(id, token?.let(::sha256) ?: ByteArray(32))) {
        EnrolResult.NotApproved -> respond(HttpStatusCode.Accepted)
        EnrolResult.Invalid -> {
            service.pairingFailures.recordFailure(address)
            fail(HttpStatusCode.Unauthorized, "token_invalid")
        }
        is EnrolResult.Enrolled -> {
            val deviceToken = newToken(service.random)
            val added = try {
                withContext(Dispatchers.IO) { service.store.enrolDevice(result.vault, result.opener, result.device, sha256(deviceToken)) }
            } catch (e: Exception) {
                // Nothing was given: the device asks again.
                service.mailboxes.release(id)
                throw e
            }
            when (added) {
                AddDeviceResult.ADDED -> Unit
                AddDeviceResult.EXISTS -> {
                    service.mailboxes.release(id)
                    return fail(HttpStatusCode.Conflict, "device_exists")
                }
                AddDeviceResult.REFUSED -> {
                    service.mailboxes.closeOf(result.vault, result.opener)
                    return fail(HttpStatusCode.Unauthorized, "token_invalid")
                }
            }
            response.header(HttpHeaders.CacheControl, "no-store")
            respondText(
                json.encodeToString(DeviceTokenResponse.serializer(), DeviceTokenResponse(encodeBase64Url(deviceToken))),
                ContentType.Application.Json,
                HttpStatusCode.Created,
            )
        }
    }
}
