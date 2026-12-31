package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingCall
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal class ErrorResponse(val code: String)

@Serializable
internal class DeviceTokenResponse(val deviceToken: String)

@Serializable
internal class VaultResponse(val vault: String)

/** A request body: a keyring in base64url is 700 000 characters at most, 1 MiB is far more than enough. */
internal const val MAX_BODY = 1_048_576L

internal val json = Json { ignoreUnknownKeys = false }

/** An error as `spec/api/sync-v1.yaml` says: a stable code, never a value taken from the request. */
internal suspend fun RoutingCall.fail(status: HttpStatusCode, code: String) =
    respondText(json.encodeToString(ErrorResponse.serializer(), ErrorResponse(code)), ContentType.Application.Json, status)

/**
 * The body as text, read no further than [max] bytes whatever the headers say (a body sent in chunks has no length to check), or null when it is
 * longer: at most [max] + 1 bytes are ever held.
 */
internal suspend fun RoutingCall.receiveBoundedText(max: Long): String? {
    val bytes = receiveChannel().readRemaining(max + 1).readByteArray()
    return if (bytes.size > max) null else bytes.decodeToString()
}

/** What a request holds in memory to read or write an attachment: a chunk, its copy in the channel, and one more for what is moving. */
internal const val STREAM_BYTES = 3L * CHUNK_BYTES

/** Runs [answer] while [bytes] are counted in the memory of the server, or answers 429 when the requests under way leave no room. */
internal suspend fun RoutingCall.holding(service: SyncService, bytes: Long, answer: suspend () -> Unit) {
    if (service.memory.holding(bytes, answer) == null) {
        response.header(HttpHeaders.RetryAfter, "5")
        fail(HttpStatusCode.TooManyRequests, "rate_limited")
    }
}

/** What [read] gives of a body of [size] bytes, null when it comes too slowly. */
internal suspend fun <T : Any> SyncService.receiving(size: Long, read: suspend () -> T): T? =
    withTimeoutOrNull(bodyGraceMillis + size * 1000 / SyncService.SLOWEST_BYTES_PER_SECOND) { read() }
