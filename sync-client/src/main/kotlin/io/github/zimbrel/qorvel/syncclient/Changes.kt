package io.github.zimbrel.qorvel.syncclient

import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What the storage says changed, never what. [Resumed] is the client's own: the stream was cut and is back, so something may have been missed. */
enum class Change { Entries, Snapshot, Keyring, Resumed }

/**
 * The change stream of the vault: one [Change] per event, and [Change.Resumed] each time the stream comes back after a cut, for the device
 * to read again from its cursor. Cold: it connects when collected and stops when the collector does; nothing keeps it alive, and an app that
 * is closed holds no connection. After a cut or a refusal it waits ([HttpSyncStore.reconnectMillis], doubled each time up to
 * [HttpSyncStore.maxReconnectMillis], with some jitter) before it asks again, so a storage that is down is never hammered.
 * Each connection waits for [mayConnect] to return, and for what is no storage to be asked again ([StoragePace]).
 */
fun HttpSyncStore.changes(mayConnect: suspend () -> Unit = {}): Flow<Change> = channelFlow {
    var wait = reconnectMillis
    var cut = false
    while (true) {
        var openedAt: TimeMark? = null
        pace.awaitOpen()
        mayConnect()
        try {
            readStream(this@changes, this) {
                openedAt = TimeSource.Monotonic.markNow()
                if (cut) send(Change.Resumed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A cut, a refusal, a storage that is down: the wait below is the answer to all of them.
        }
        cut = true
        // One that is cut as soon as it opens, by a proxy for instance, is no better than a refusal.
        if ((openedAt?.elapsedNow()?.inWholeMilliseconds ?: 0) > wait) wait = reconnectMillis
        // Spread out: a storage that comes back gets its devices one after the other, not all at once.
        delay(wait + (Math.random() * wait / 4).toLong())
        wait = (wait * 2).coerceAtMost(maxReconnectMillis)
    }
}

private val EVENTS = mapOf("entries" to Change.Entries, "snapshot" to Change.Snapshot, "keyring" to Change.Keyring)

/** One connection: returns when the storage ends the stream or stays silent for too long, throws when it cannot connect. */
private suspend fun readStream(store: HttpSyncStore, out: ProducerScope<Change>, onOpen: suspend () -> Unit) {
    val request = store.client.prepareGet(store.base + "/changes") { header(HttpHeaders.Authorization, "Bearer ${store.deviceToken}") }
    store.pace.asking { turn -> request.execute { response ->
        store.noteDate(turn.hear(response))
        if (response.status != HttpStatusCode.OK) throw SyncHttpException(response.status.value, null, response.headers[HttpHeaders.RetryAfter]?.toLongOrNull())
        onOpen()
        val lines = response.bodyAsChannel()
        var event: String? = null
        while (true) {
            // The heartbeat comes every 25 seconds: a stream silent for longer than the idle timeout is a cut one that nobody told us about.
            val line = withTimeoutOrNull(store.idleTimeoutMillis) { lines.readUTF8Line() ?: END } ?: return@execute
            if (line == END) return@execute
            when {
                line.startsWith("event:") -> event = line.substring(6).trim()
                line.isEmpty() -> {
                    event?.let { EVENTS[it] }?.let { out.send(it) }
                    event = null
                }
            }
        }
    } }
}

private const val END = "\u0000end"
