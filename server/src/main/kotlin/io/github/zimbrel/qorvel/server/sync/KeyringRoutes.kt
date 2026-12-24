package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The hash of the keyring that the caller saw in force, in base64url. */
internal const val KEYRING_HASH = "X-QorveL-Keyring-Hash"

/** The last version that the 24 words signed, as far as the storage knows. */
internal const val WORDS_VERSION = "X-QorveL-Words-Version"

private val VERSION = Regex("^[1-9][0-9]{0,9}$")

/** Reads the keyring in force and every version kept; swaps the keyring in force under `If-Match`. */
internal fun Route.keyringRoutes(service: SyncService) {
    get("/vaults/{vault}/keyring") { call.readKeyring(service, null) }
    get("/vaults/{vault}/keyring/{version}") { call.readKeyring(service, call.parameters["version"].orEmpty()) }
    put("/vaults/{vault}/keyring") { call.swapKeyring(service) }
}

private suspend fun RoutingCall.readKeyring(service: SyncService, versionText: String?) {
    val caller = authenticate(service) ?: return
    if (caller !is Caller.Device || caller.vault != parameters["vault"]) return forbidden()
    val version = versionText?.let { text -> text.takeIf { VERSION.matches(it) }?.toLong()?.takeIf { it <= 4_294_967_295L } ?: return fail(HttpStatusCode.BadRequest, "malformed") }
    val found = withContext(Dispatchers.IO) {
        if (version == null) service.store.keyringInForce(caller.vault)?.let { inForce ->
            service.store.wordsVersion(caller.vault)?.let { response.header(WORDS_VERSION, "$it") }
            inForce.version to inForce.bytes
        } else service.store.keyringVersion(caller.vault, version)?.let { version to it }
    } ?: return fail(HttpStatusCode.NotFound, "not_found")
    response.header(HttpHeaders.ETag, "\"${found.first}\"")
    respondBytes(found.second, ContentType.Application.OctetStream)
}

private suspend fun RoutingCall.swapKeyring(service: SyncService) {
    val caller = authenticate(service) ?: return
    if (caller.vault != parameters["vault"]) return forbidden()
    val ifMatch = request.header(HttpHeaders.IfMatch) ?: return fail(HttpStatusCode.PreconditionRequired, "if_match_required")
    val expected = IF_MATCH.matchEntire(ifMatch)?.groupValues?.get(1)?.toLongOrNull() ?: return fail(HttpStatusCode.BadRequest, "malformed")
    val hash = request.header(KEYRING_HASH)?.let { text -> decodeBase64Url(text)?.takeIf { it.size == 32 } ?: return fail(HttpStatusCode.BadRequest, "malformed") }
    if (caller is Caller.Recovery && hash == null) return fail(HttpStatusCode.PreconditionRequired, "keyring_hash_required")
    // By token and not by vault: whoever has a stolen one would otherwise hold up the keyring that shuts it out.
    if (caller is Caller.Device) service.keyringRate.hit(caller.key)?.let { return tooMany(it) }
    val length = request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: return fail(HttpStatusCode.BadRequest, "malformed")
    if (length > StorageLimits.KEYRING_BYTES) return fail(HttpStatusCode.PayloadTooLarge, "too_large")
    val next = receive<ByteArray>()
    if (next.size.toLong() != length) return fail(HttpStatusCode.BadRequest, "malformed")
    // The recovery token may follow any version kept; a device only the one in force.
    val result = withContext(Dispatchers.IO) {
        service.store.swapKeyring(caller.vault, expected, next, caller is Caller.Recovery, service.quotaBytes, hash, (caller as? Caller.Device)?.device)
            .also { if (it is SwapResult.Swapped) service.forgetRevoked(caller.vault) }
    }
    when (result) {
        is SwapResult.Swapped -> {
            service.changes.publish(caller.vault, ChangeEvent.KEYRING)
            response.header(HttpHeaders.ETag, "\"${result.version}\"")
            respond(HttpStatusCode.NoContent)
        }
        SwapResult.Forbidden -> forbidden()
        SwapResult.Changed -> fail(HttpStatusCode.PreconditionFailed, "keyring_changed")
        SwapResult.Malformed -> fail(HttpStatusCode.BadRequest, "malformed")
        SwapResult.QuotaExceeded -> fail(HttpStatusCode.PayloadTooLarge, "quota_exceeded")
    }
}
