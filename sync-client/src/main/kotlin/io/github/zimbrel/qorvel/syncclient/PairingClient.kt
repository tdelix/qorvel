package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.vault.PairingOverException
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

enum class PairingSlot(val text: String) { Commitment("commitment"), Response("response"), Reveal("reveal") }

/**
 * The pairing mailbox is gone: closed by either side, expired after its 5 minutes, or never there. The storage answers alike for all
 * three, and so does this. No message: nothing of the request, mailbox identifier included, is kept in an exception.
 */
class PairingEnded : PairingOverException("pairing mailbox gone")

/** The storage could not be reached, or answered a server fault; the identifier of the mailbox and the cause are left out on purpose. */
class PairingUnreachable(val retryAfterSeconds: Long? = null) : Exception("pairing storage unavailable")

/**
 * A refusal with its stable code (`slot_taken`, `device_exists`, ...), nothing else of the request. Something else than the storage refused too often when there is a
 * [retryAfterSeconds]: nothing is asked before that, even by the user.
 */
class PairingRefused(val status: Int, val code: String?, val retryAfterSeconds: Long? = null) : Exception("pairing refused: $status ${code.orEmpty()}")

/** What the exchange of the enrolment token gave. */
sealed interface Enrolment {
    /** Not approved yet: ask again. */
    data object NotYet : Enrolment

    class Enrolled(val deviceToken: String) : Enrolment
}

/**
 * The routes of device pairing (`spec/crypto/pairing-v1.md`) against a Docker storage, from both sides. A is signed in and holds a
 * [deviceToken]; B has none and uses the mailbox identifier alone.
 *
 * It asks for nothing by itself: every request is a call, and the waits ([waitSlot], [waitEnrolment]) end when the caller cancels, when the
 * mailbox is gone ([PairingEnded]) or after the [deadlineMillis] the caller gave. Never two requests at once: one lock covers each request.
 * While a mailbox is open a wait asks again after [pollMillis] (5 s); only a storage that is down is left alone for longer
 * ([backoffMillis], 8 s: a mailbox lives 5 minutes, and whoever holds the other device waits), or for as long as it asks with `Retry-After`. No
 * mailbox identifier, token or hash is written anywhere or put in an exception.
 *
 * @param answerMillis how long a request may take, its whole answer read: a storage that gives a byte now and then is never silent for the client.
 */
class PairingClient(
    private val client: HttpClient,
    baseUrl: String,
    private val deviceToken: String? = null,
    private val pollMillis: Long = 5_000,
    private val backoffMillis: Long = 8_000,
    private val pace: StoragePace = StoragePace(),
    private val answerMillis: Long = 60_000,
) {
    private val base = baseUrl.trimEnd('/') + "/api/v1"
    private val lock = Mutex()

    private suspend fun send(method: HttpMethod, path: String, bearer: String? = null, block: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {}): Answer =
        lock.withLock {
            try {
                // Not `withTimeout`: its failure would pass for the end of the one who asks.
                withTimeoutOrNull(answerMillis) {
                    pace.asking { turn ->
                        val request = client.prepareRequest(base + path) {
                            this.method = method
                            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                            block()
                        }
                        request.execute { response -> response.asAnswer(turn) }
                    }
                } ?: throw PairingUnreachable()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SyncHttpException) {
                // No storage answers there: the mailbox would be gone before it is asked again.
                throw PairingRefused(0, "unreachable", pace.secondsBeforeAnother())
            } catch (_: Exception) {
                // Whatever the engine says may hold the address asked for, the identifier with it.
                throw PairingUnreachable()
            }
        }

    /** What the storage answered, read whole. */
    private class Answer(val status: HttpStatusCode, val headers: Headers, val bytes: ByteArray) {
        fun text(): String = bytes.decodeToString()
    }

    /** Whoever has an address typed or read may be anybody, and answer without end: what no storage would say is not that of one, and goes with its connection. */
    private suspend fun HttpResponse.asAnswer(turn: StoragePace.Turn): Answer {
        val body = bodyAsChannel()
        val read = ByteArray(LARGEST_ANSWER + 1)
        var size = 0
        while (size < read.size) {
            val count = body.readAvailable(read, size, read.size - size)
            if (count < 0) break
            size += count
        }
        val answer = Answer(status, headers, read.copyOf(size))
        val isTooLong = size > LARGEST_ANSWER
        if (isTooLong && status.value in 200..299) turn.refusedByAnother()
        turn.hear(status, contentType(), { if (isTooLong) null else codeIn(answer.text()) }, { size > 0 })
        return answer
    }

    private fun Answer.refuse(): Nothing {
        if (status.value >= 500 || status == HttpStatusCode.TooManyRequests) throw PairingUnreachable(headers[HttpHeaders.RetryAfter]?.toLongOrNull())
        throw PairingRefused(status.value, codeIn(text()))
    }

    /** The user is there, and waits. */
    fun askAgain() = pace.askAgain()

    private fun json(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject(block).toString()

    /** A opens a mailbox for 5 minutes; the seconds it lives are returned. */
    suspend fun open(vault: String, mailbox: String): Int {
        askAgain()
        val response = send(HttpMethod.Post, "/vaults/$vault/pairing", requireToken()) {
            contentType(ContentType.Application.Json)
            setBody(json { put("mailbox", mailbox) })
        }
        if (response.status != HttpStatusCode.Created) response.refuse()
        return Json.parseToJsonElement(response.text()).jsonObject["expiresIn"]!!.jsonPrimitive.content.toInt()
    }

    /**
     * Leaves [bytes] in a slot, once. `response` is A's and sends the device token; `commitment` may carry the SHA-256 of the token B keeps
     * to give the pairing up ([closeTokenHash]).
     */
    suspend fun fill(mailbox: String, slot: PairingSlot, bytes: ByteArray, closeTokenHash: ByteArray? = null) {
        // It begins by it.
        if (slot == PairingSlot.Commitment) askAgain()
        val response = send(HttpMethod.Put, "/pairing/$mailbox/${slot.text}", if (slot == PairingSlot.Response) requireToken() else null) {
            if (closeTokenHash != null) header("X-Close-Token-Hash", base64Url.encode(closeTokenHash))
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }
        if (response.status == HttpStatusCode.NotFound) throw PairingEnded()
        if (response.status != HttpStatusCode.NoContent) response.refuse()
    }

    /** What a slot holds now: null while it is empty. */
    suspend fun read(mailbox: String, slot: PairingSlot): ByteArray? {
        val response = send(HttpMethod.Get, "/pairing/$mailbox/${slot.text}")
        return when (response.status) {
            HttpStatusCode.OK -> response.bytes
            HttpStatusCode.NoContent -> null
            HttpStatusCode.NotFound -> throw PairingEnded()
            else -> response.refuse()
        }
    }

    /** A names the new device and the hash of the enrolment token, once. */
    suspend fun approve(vault: String, mailbox: String, device: String, enrolmentTokenHash: ByteArray) {
        val response = send(HttpMethod.Put, "/vaults/$vault/pairing/$mailbox/approval", requireToken()) {
            contentType(ContentType.Application.Json)
            setBody(json { put("device", device); put("enrolmentTokenHash", base64Url.encode(enrolmentTokenHash)) })
        }
        if (response.status == HttpStatusCode.NotFound) throw PairingEnded()
        if (response.status != HttpStatusCode.NoContent) response.refuse()
    }

    /** B shows the enrolment token, once: [Enrolment.NotYet] before the approval. */
    suspend fun enrol(mailbox: String, enrolmentToken: ByteArray): Enrolment {
        val response = send(HttpMethod.Post, "/pairing/$mailbox/enrolment", base64Url.encode(enrolmentToken))
        return when (response.status) {
            HttpStatusCode.Accepted -> Enrolment.NotYet
            HttpStatusCode.Created -> Enrolment.Enrolled(Json.parseToJsonElement(response.text()).jsonObject["deviceToken"]!!.jsonPrimitive.content)
            // Unknown, expired, already used, or the wrong token: told alike.
            HttpStatusCode.Unauthorized -> throw PairingEnded()
            else -> response.refuse()
        }
    }

    /** A gives the pairing up: the mailbox is deleted (also when it is already gone). */
    suspend fun close(vault: String, mailbox: String) {
        val response = send(HttpMethod.Delete, "/vaults/$vault/pairing/$mailbox", requireToken())
        if (response.status != HttpStatusCode.NoContent) response.refuse()
    }

    /** B gives it up with the token whose hash it left with the commitment. */
    suspend fun closeByCommitter(mailbox: String, closeToken: ByteArray) {
        val response = send(HttpMethod.Delete, "/pairing/$mailbox", base64Url.encode(closeToken))
        if (response.status == HttpStatusCode.Unauthorized) throw PairingEnded()
        if (response.status != HttpStatusCode.NoContent) response.refuse()
    }

    /** Asks for a slot until it is filled: 5 s apart, then 8 s (or what `Retry-After` says) when the storage is down. */
    suspend fun waitSlot(mailbox: String, slot: PairingSlot, deadlineMillis: Long = Long.MAX_VALUE): ByteArray =
        poll(deadlineMillis) { read(mailbox, slot) }

    /** Shows the enrolment token until the opener has approved, then returns the device token. */
    suspend fun waitEnrolment(mailbox: String, enrolmentToken: ByteArray, deadlineMillis: Long = Long.MAX_VALUE): String =
        poll(deadlineMillis) { (enrol(mailbox, enrolmentToken) as? Enrolment.Enrolled)?.deviceToken }

    private suspend fun <T : Any> poll(deadlineMillis: Long, attempt: suspend () -> T?): T {
        val end = System.nanoTime() + deadlineMillis.coerceAtMost(Long.MAX_VALUE / 2_000_000L) * 1_000_000L
        while (true) {
            val wait = try {
                attempt()?.let { return it }
                pollMillis
            } catch (e: PairingUnreachable) {
                // Down, or told to wait: the storage is left alone for longer.
                e.retryAfterSeconds?.let { maxOf(it * 1_000, pollMillis) } ?: backoffMillis
            }
            if (System.nanoTime() + wait * 1_000_000L > end) throw PairingEnded()
            delay(wait)
        }
    }

    private fun requireToken(): String = checkNotNull(deviceToken) { "this side of the pairing has no device token" }

    private companion object {
        /** Far more than any answer about a mailbox, whose messages hold a thousand bytes at most. */
        const val LARGEST_ANSWER = 16 * 1_024
    }
}
