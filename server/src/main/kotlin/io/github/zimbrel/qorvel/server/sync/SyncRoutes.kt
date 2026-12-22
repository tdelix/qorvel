package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.http.ContentType
import io.ktor.server.plugins.origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.SecureRandom

/** What the sync routes need: the store, the hash of the creation code, the limit on wrong codes. */
class SyncService(
    val store: SyncStore,
    val creationCodeHash: ByteArray,
    val limiter: FailureLimiter,
    val random: SecureRandom = SecureRandom(),
)

@Serializable
private class CreateVaultRequest(val vault: String, val device: String, val recoveryTokenHash: String, val keyring: String)

@Serializable
private class DeviceTokenResponse(val deviceToken: String)

@Serializable
private class ErrorResponse(val code: String)

private const val CREATION_CODE_HEADER = "X-QorveL-Creation-Code"

/** A body of a vault's creation holds a keyring (524 288 bytes padded at most) in base64url: 1 MiB is far more than enough. */
private const val MAX_BODY = 1_048_576L

private val json = Json { ignoreUnknownKeys = false }

private suspend fun RoutingCall.fail(status: HttpStatusCode, code: String) =
    respondText(json.encodeToString(ErrorResponse.serializer(), ErrorResponse(code)), ContentType.Application.Json, status)

/** `POST /api/v1/vaults`: creates a vault when the creation code is right. */
fun Route.syncRoutes(service: SyncService) {
    route("/api/v1") {
        post("/vaults") { call.createVault(service) }
    }
}

private suspend fun RoutingCall.createVault(service: SyncService) {
    val address = request.origin.remoteAddress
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
        json.decodeFromString(CreateVaultRequest.serializer(), receiveText())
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

    val token = newToken(service.random)
    val result = withContext(Dispatchers.IO) {
        service.store.createVault(body.vault, body.device, recoveryHash, keyring, header.version, sha256(token))
    }
    when (result) {
        CreateResult.Exists -> fail(HttpStatusCode.Conflict, "vault_exists")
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
