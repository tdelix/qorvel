package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.crypto.isStorageOrigin
import io.github.zimbrel.qorvel.core.vault.KeyringVersion
import io.github.zimbrel.qorvel.spec.store.Cursor
import io.github.zimbrel.qorvel.spec.store.KeptSnapshots
import io.github.zimbrel.qorvel.spec.store.Limits
import io.github.zimbrel.qorvel.spec.store.Page
import io.github.zimbrel.qorvel.spec.store.SnapshotRef
import io.github.zimbrel.qorvel.spec.store.StoreError
import io.github.zimbrel.qorvel.spec.store.StoreException
import io.github.zimbrel.qorvel.spec.store.SyncStore
import io.github.zimbrel.qorvel.spec.store.Versioned
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.fromHttpToGmtDate
import io.ktor.utils.io.readAvailable
import kotlin.time.Instant
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Sink
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The storage answered with something the contract has no name for: a refusal of the token, the rate, the quota, or a server fault. */
class SyncHttpException(
    val status: Int,
    val code: String?,
    val retryAfterSeconds: Long? = null,
    /** What answered is not a storage: it is out of reach, and is to be left alone for [retryAfterSeconds] ([StoragePace]). */
    val isForeign: Boolean = false,
) : Exception("HTTP $status ${code.orEmpty()}")

/**
 * The [SyncStore] of one vault on a Docker storage, over HTTP (`spec/api/sync-v1.yaml`). The [client] is given, with its engine; the
 * [deviceToken] is the bearer of every request and is never written anywhere by this class. Nothing here starts by itself: a call is a
 * request, and [changes] is a flow that runs only while someone collects it.
 *
 * @param baseUrl the origin of the storage. In clear it is refused, but for this very device.
 */
class HttpSyncStore(
    internal val client: HttpClient,
    baseUrl: String,
    private val vault: String,
    internal val deviceToken: String,
    /** How long a change stream may stay silent, heartbeat included, before it is taken for cut. */
    internal val idleTimeoutMillis: Long = 70_000,
    /** The wait before the first reconnection; doubled each time, up to [maxReconnectMillis]. */
    internal val reconnectMillis: Long = 2_000,
    internal val maxReconnectMillis: Long = 120_000,
    /** Told the `Date` of each answer, at the moment it arrives: what a clock guard measures the device clock against. */
    private val onServerDate: (Instant) -> Unit = {},
    /** How long an answer may take; [changes] has no such end. */
    private val time: AnswerTime = AnswerTime(),
    /** That of the storage, which all that asks something of it is to have in common. */
    internal val pace: StoragePace = StoragePace(),
) : SyncStore {
    init {
        require(isStorageOrigin(baseUrl.trimEnd('/'))) { "not the origin of a storage" }
    }

    internal val base = baseUrl.trimEnd('/') + "/api/v1/vaults/" + vault

    @Volatile
    internal var lastDate: Instant? = null

    /** The `Date` of the latest answer of the storage, for the device to compare with its own clock; null before any answer. */
    val serverDate: Instant? get() = lastDate

    /** The answer is there whole. [bytes]: how many are sent or received, when they may be many. */
    internal suspend fun send(
        method: HttpMethod,
        path: String,
        bytes: Long = 0,
        block: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse {
        val response = inTime(bytes) {
            pace.asking { turn ->
                turn.hear(
                    client.request(base + path) {
                        this.method = method
                        header(HttpHeaders.Authorization, "Bearer $deviceToken")
                        block()
                    },
                )
            }
        }
        noteDate(response)
        return response
    }

    // Not `withTimeout`: its failure would pass for the end of the one who asks.
    private suspend fun <T : Any> inTime(bytes: Long, request: suspend () -> T): T =
        withTimeoutOrNull(time.millisFor(bytes)) { request() } ?: throw SyncHttpException(0, "unreachable")

    internal fun noteDate(response: HttpResponse) {
        // Not java.time, which Android 7 does not have.
        val date = response.headers[HttpHeaders.Date]?.let { text -> runCatching { Instant.fromEpochMilliseconds(text.fromHttpToGmtDate().timestamp) }.getOrNull() } ?: return
        lastDate = date
        onServerDate(date)
    }

    /** The error of a refusal: one the contract names, or a [SyncHttpException]. */
    private suspend fun HttpResponse.refusal(): Nothing {
        val code = code()
        val named = when (code) {
            "malformed" -> StoreError.Malformed
            "too_large" -> StoreError.TooLarge
            "entry_exists" -> StoreError.EntryExists
            "blob_exists" -> StoreError.BlobExists
            "blob_missing" -> StoreError.BlobMissing
            "snapshot_older" -> StoreError.SnapshotOlder
            "cursor_invalid" -> StoreError.CursorInvalid
            "epoch_older" -> StoreError.EpochOlder
            "epoch_newer" -> StoreError.EpochNewer
            else -> null
        }
        if (named != null) throw StoreException(named)
        throw SyncHttpException(status.value, code, headers[HttpHeaders.RetryAfter]?.toLongOrNull())
    }

    private suspend fun HttpResponse.require(vararg ok: HttpStatusCode): HttpResponse {
        if (status !in ok) refusal()
        return this
    }

    override suspend fun append(entries: List<ByteArray>, blobs: List<String>): Cursor {
        val body = buildJsonObject {
            put("entries", buildJsonArray { entries.forEach { add(kotlinx.serialization.json.JsonPrimitive(base64Url.encode(it))) } })
            if (blobs.isNotEmpty()) put("blobs", buildJsonArray { blobs.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        }.toString()
        val response = send(HttpMethod.Post, "/entries", body.length.toLong()) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.require(HttpStatusCode.OK)
        return Cursor(Json.parseToJsonElement(response.bodyAsText()).jsonObject["cursor"]!!.jsonPrimitive.content)
    }

    override suspend fun readSince(after: Cursor?, limit: Int): Page {
        val query = buildString {
            append("?limit=").append(limit)
            // A cursor is the storage's own text; it is sent encoded, whatever it holds.
            if (after != null) append("&after=").append(after.value.encodeURLParameter())
        }
        val json = Json.parseToJsonElement(send(HttpMethod.Get, "/entries$query", PAGE_BYTES).require(HttpStatusCode.OK).bodyAsText()).jsonObject
        val snapshot = (json["snapshot"] as? JsonObject)?.let(::snapshotOf)
        return Page(
            json["entries"]!!.jsonArray.map { base64Url.decode(it.jsonPrimitive.content) },
            Cursor(json["cursor"]!!.jsonPrimitive.content),
            json["more"]!!.jsonPrimitive.boolean,
            snapshot,
        )
    }

    private fun snapshotOf(json: JsonObject) = SnapshotRef(
        json["blob"]!!.jsonPrimitive.content,
        base64Url.decode(json["header"]!!.jsonPrimitive.content),
        Cursor(json["covers"]!!.jsonPrimitive.content),
    )

    /** None from a server that is too old to give them. */
    override suspend fun snapshots(): KeptSnapshots {
        val response = send(HttpMethod.Get, "/snapshots")
        if (response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.MethodNotAllowed) return KeptSnapshots(emptyList(), isWhole = null)
        val json = Json.parseToJsonElement(response.require(HttpStatusCode.OK).bodyAsText()).jsonObject
        return KeptSnapshots(json["snapshots"]!!.jsonArray.map { snapshotOf(it.jsonObject) }, json["whole"]!!.jsonPrimitive.boolean)
    }

    override suspend fun putSnapshot(snapshot: SnapshotRef) {
        val body = buildJsonObject {
            put("blob", snapshot.blob)
            put("header", base64Url.encode(snapshot.header))
            put("covers", snapshot.covers.value)
        }
        send(HttpMethod.Post, "/snapshots") {
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }.require(HttpStatusCode.NoContent)
    }

    override suspend fun putBlob(id: String, size: Long, chunks: Sequence<ByteArray>, forEntry: Boolean) =
        sendBlob(if (forEntry) "/blobs/$id?for=entry" else "/blobs/$id", size, chunks)

    /** Stores the state that a snapshot is about to name: a vault that is full still has room for it. */
    suspend fun putState(id: String, bytes: ByteArray) = sendBlob("/blobs/$id?for=snapshot", bytes.size.toLong(), sequenceOf(bytes))

    private suspend fun sendBlob(path: String, size: Long, chunks: Sequence<ByteArray>) {
        // Refused without reading the source when it is over the limit.
        if (size > Limits.BLOB_BYTES) throw StoreException(StoreError.TooLarge)
        // The whole body is read before the first byte leaves: a source that fails leaves the storage untouched, and a body of another
        // length than announced is never sent.
        val bytes = java.io.ByteArrayOutputStream(size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).also { out -> chunks.forEach { out.write(it) } }.toByteArray()
        if (bytes.size.toLong() != size) throw StoreException(StoreError.Malformed)
        send(HttpMethod.Put, path, size) {
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }.require(HttpStatusCode.Created)
    }

    override suspend fun getBlob(id: String): ByteArray? {
        val response = send(HttpMethod.Get, "/blobs/$id", Limits.BLOB_BYTES)
        if (response.status == HttpStatusCode.NotFound) return null
        return response.require(HttpStatusCode.OK).bodyAsBytes()
    }

    /** As [getBlob], but written to [to] as it comes, and left at [most] bytes. False when there is none. */
    internal suspend fun readBlob(id: String, to: Sink, most: Long): Boolean {
        val request = client.prepareRequest("$base/blobs/$id") {
            method = HttpMethod.Get
            header(HttpHeaders.Authorization, "Bearer $deviceToken")
        }
        // What is left of a longer answer goes with its connection.
        return inTime(minOf(most, Limits.BLOB_BYTES)) {
            pace.asking { turn -> request.execute { response ->
                noteDate(turn.hear(response))
                if (response.status == HttpStatusCode.NotFound) return@execute false
                val body = response.require(HttpStatusCode.OK).bodyAsChannel()
                val chunk = ByteArray(READ_BYTES)
                var left = most
                while (left > 0) {
                    val read = body.readAvailable(chunk, 0, minOf(left, chunk.size.toLong()).toInt())
                    if (read < 0) break
                    to.write(chunk, 0, read)
                    left -= read
                }
                true
            } }
        }
    }

    override suspend fun keyring(): Versioned<ByteArray> = keyringInForce().let { Versioned(it.version, it.bytes) }

    internal suspend fun keyringInForce(): KeyringVersion {
        val response = send(HttpMethod.Get, "/keyring").require(HttpStatusCode.OK)
        val version = response.headers[HttpHeaders.ETag]?.trim('"')?.toLongOrNull() ?: throw SyncHttpException(response.status.value, "no_version")
        return KeyringVersion(version, response.bodyAsBytes(), response.headers["X-QorveL-Words-Version"]?.toLongOrNull())
    }

    override suspend fun keyringVersion(version: Long): ByteArray? {
        val response = send(HttpMethod.Get, "/keyring/$version")
        if (response.status == HttpStatusCode.NotFound) return null
        return response.require(HttpStatusCode.OK).bodyAsBytes()
    }

    /** One keyring per version on this storage: its swap is conditional, so a fork cannot be written. */
    override suspend fun keyringBranches(version: Long): List<ByteArray> = listOfNotNull(keyringVersion(version))

    override suspend fun swapKeyring(expected: Long, next: ByteArray): Boolean = swapKeyring(expected, next, inForce = null)

    /** [inForce], the hash of the keyring seen in force, goes with the recovery token. */
    internal suspend fun swapKeyring(expected: Long, next: ByteArray, inForce: ByteArray?): Boolean {
        val response = send(HttpMethod.Put, "/keyring") {
            header(HttpHeaders.IfMatch, "\"$expected\"")
            inForce?.let { header("X-QorveL-Keyring-Hash", base64Url.encode(it)) }
            contentType(ContentType.Application.OctetStream)
            setBody(next)
        }
        return when (response.status) {
            HttpStatusCode.NoContent -> true
            HttpStatusCode.PreconditionFailed -> false
            else -> response.refusal()
        }
    }

    /** Revokes the token of [device]: it is not of [SyncStore], as a storage made of files has none. */
    suspend fun dropDevice(device: String) {
        send(HttpMethod.Delete, "/devices/$device").require(HttpStatusCode.NoContent)
    }

    private companion object {
        const val READ_BYTES = 64 * 1024

        /** What a storage gives at once of the journal, 8 MiB, as text. */
        const val PAGE_BYTES = 12L * 1024 * 1024
    }
}
