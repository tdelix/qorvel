package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
private class CreateVaultRequest(val vault: String, val device: String, val recoveryTokenHash: String, val keyring: String)

private const val CREATION_CODE_HEADER = "X-QorveL-Creation-Code"

/** `POST /vaults`: creates a vault when the creation code is right. */
internal fun Route.vaultRoutes(service: SyncService) {
    post("/vaults") { call.createVault(service) }
}

private suspend fun RoutingCall.createVault(service: SyncService) {
    val address = clientAddress(service)
    service.limiter.retryAfterSeconds(address)?.let { seconds ->
        response.header(HttpHeaders.RetryAfter, seconds.toString())
        return fail(HttpStatusCode.TooManyRequests, "rate_limited")
    }
    // The code is compared before anything else is read, always in the same way, whether it is missing, short or wrong.
    val provided = request.header(CREATION_CODE_HEADER).orEmpty().trim()
    if (!constantTimeEquals(sha256(provided.toByteArray()), service.creationCodeHash)) {
        service.limiter.recordFailure(address)
        return fail(HttpStatusCode.Forbidden, "creation_code_refused")
    }
    if ((request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: 0L) > MAX_BODY) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val body = try {
        json.decodeFromString(CreateVaultRequest.serializer(), (receiveBoundedText(MAX_BODY) ?: return fail(HttpStatusCode.PayloadTooLarge, "too_large")))
    } catch (e: SerializationException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    } catch (e: IllegalArgumentException) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    }
    val recoveryHash = decodeBase64Url(body.recoveryTokenHash)
    val keyring = decodeBase64Url(body.keyring)
    if (!isId(body.vault) || !isId(body.device) || body.device == RECOVERY_DEVICE_ID ||
        recoveryHash == null || recoveryHash.size != 32 || keyring == null
    ) {
        return fail(HttpStatusCode.BadRequest, "malformed")
    }
    if (keyring.size > MAX_BODY) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val header = KeyringHeader.parse(keyring)
    if (header == null || header.vault != body.vault) return fail(HttpStatusCode.BadRequest, "malformed")
    if (keyring.size > service.quotaBytes) return fail(HttpStatusCode.PayloadTooLarge, "quota_exceeded")

    if (service.isDiskFull(keyring.size.toLong())) return fail(HttpStatusCode.InsufficientStorage, "storage_full")

    val token = newToken(service.random)
    val result = withContext(Dispatchers.IO) {
        service.store.createVault(body.vault, body.device, recoveryHash, keyring, header.version, sha256(token), service.maxVaults)
    }
    when (result) {
        CreateResult.Exists -> fail(HttpStatusCode.Conflict, "vault_exists")
        CreateResult.TooMany -> fail(HttpStatusCode.InsufficientStorage, "storage_full")
        CreateResult.Created -> {
            response.header(HttpHeaders.CacheControl, "no-store")
            respondText(
                json.encodeToString(DeviceTokenResponse.serializer(), DeviceTokenResponse(encodeBase64Url(token))),
                ContentType.Application.Json,
                HttpStatusCode.Created,
            )
        }
    }
}
