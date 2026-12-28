package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.routing.RoutingCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Who is calling, from the token alone. [key] names the token in the rate limit and nowhere else: it is a hash. */
internal sealed interface Caller {
    val vault: String
    val key: String

    class Device(override val vault: String, val device: String, override val key: String) : Caller

    class Recovery(override val vault: String, override val key: String) : Caller
}

/** What [Caller.key] is for the token of this [hash]. */
internal fun callerKey(hash: ByteArray): String = encodeBase64Url(sha256(hash))

private val TOKEN_TEXT = Regex("^[A-Za-z0-9_-]{43}$")

/** The 32 bytes of the bearer token, or null when the header is anything else. */
private fun RoutingCall.bearer(): ByteArray? {
    val value = request.header(HttpHeaders.Authorization) ?: return null
    if (!value.startsWith("Bearer ", ignoreCase = true)) return null
    val text = value.substring(7)
    return if (TOKEN_TEXT.matches(text)) decodeBase64Url(text)?.takeIf { it.size == 32 } else null
}

internal suspend fun RoutingCall.tooMany(seconds: Long) {
    response.header(HttpHeaders.RetryAfter, seconds.toString())
    fail(HttpStatusCode.TooManyRequests, "rate_limited")
}

/**
 * Finds who calls and answers on its own when it cannot go on, returning null: 401 for a missing, malformed, unknown or revoked token
 * (told alike), 429 over the rate of the token or, for a token that matches nothing, of an address that failed too often. [devices] and [recovery] say which
 * kinds of token the route looks for; a token of the other kind is then unknown, 401. The right to do the thing is the route's to check.
 */
internal suspend fun RoutingCall.authenticate(service: SyncService, devices: Boolean = true, recovery: Boolean = true): Caller? {
    val address = clientAddress(service)
    // A blocked address still has its token looked up, the same way, so that a right one goes through: behind a proxy that address may be everybody's.
    // How many lookups it gets is bounded, and the answer to a wrong token is the same 429 as before.
    val blockedFor = service.limiter.retryAfterSeconds(address)
    if (blockedFor != null && service.blockedLookups.hit(address) != null) {
        tooMany(blockedFor)
        return null
    }
    val hash = bearer()?.let(::sha256)
    val caller = if (hash == null) {
        null
    } else {
        val key = callerKey(hash)
        withContext(Dispatchers.IO) {
            val device = if (devices) service.store.authenticateDevice(hash) else null
            val vault = if (device == null && recovery) service.store.findVault(hash) else null
            when {
                device != null -> Caller.Device(device.first, device.second, key)
                vault != null -> Caller.Recovery(vault, key)
                else -> null
            }
        }
    }
    if (caller == null) {
        if (blockedFor != null) {
            // Not counted again: the failures of a blocked address stay as many as it takes to block it.
            tooMany(blockedFor)
            return null
        }
        service.limiter.recordFailure(address)
        fail(HttpStatusCode.Unauthorized, "token_invalid")
        return null
    }
    val rate = if (caller is Caller.Device) service.deviceRate else service.recoveryRate
    rate.hit(caller.key)?.let {
        tooMany(it)
        return null
    }
    return caller
}

/** 403: a valid token, of another vault or without this right. An unknown vault answers like the vault of someone else. */
internal suspend fun RoutingCall.forbidden() = fail(HttpStatusCode.Forbidden, "forbidden")
