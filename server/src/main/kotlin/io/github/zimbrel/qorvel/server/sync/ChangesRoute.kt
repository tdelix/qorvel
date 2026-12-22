package io.github.zimbrel.qorvel.server.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A comment line every 25 seconds keeps the proxies from closing a quiet stream. */
const val HEARTBEAT_MILLIS = 25_000L

/** Server-sent events: one each time the vault changes, a comment line as a heartbeat, the end when the token is revoked. */
internal fun Route.changesRoute(service: SyncService) {
    get("/vaults/{vault}/changes") { call.streamChanges(service) }
}

private suspend fun RoutingCall.streamChanges(service: SyncService) {
    val caller = authenticate(service) ?: return
    if (caller !is Caller.Device || caller.vault != parameters["vault"]) return forbidden()
    val subscriber = service.changes.subscribe(caller.vault, caller.device)
    if (subscriber == null) {
        response.header(HttpHeaders.RetryAfter, "5")
        return fail(HttpStatusCode.TooManyRequests, "rate_limited")
    }
    response.header(HttpHeaders.CacheControl, "no-store")
    // Proxies that buffer would hold the events back.
    response.header("X-Accel-Buffering", "no")
    try {
        respondBytesWriter(ContentType.Text.EventStream) { pump(service, subscriber) }
    } catch (e: Throwable) {
        // The writer closes the subscriber itself when it ends; this is for a response that never started.
        subscriber.close()
        throw e
    }
}

private suspend fun ByteWriteChannel.pump(service: SyncService, subscriber: Subscriber) {
    try {
        writeStringUtf8(": open\n\n")
        flush()
        while (!subscriber.closed) {
            val woke = withTimeoutOrNull(service.heartbeatMillis) { subscriber.signal.receiveCatching() }
            val events = subscriber.drain()
            if (woke == null) {
                // A quiet period: the token may have been revoked without the stream hearing of it.
                val active = withContext(Dispatchers.IO) { service.store.deviceActive(subscriber.vault, subscriber.device) }
                if (!active) break
                writeStringUtf8(": keepalive\n\n")
            }
            events.forEach { writeStringUtf8("event: $it\ndata: {}\n\n") }
            flush()
        }
    } finally {
        subscriber.close()
    }
}
