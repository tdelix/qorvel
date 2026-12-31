package io.github.zimbrel.qorvel.syncclient

import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * How often the address of a storage is asked, by all that asks it together, once something else answers there: a proxy that lets nobody in from this network, a page that asks to sign in,
 * another site. Such an address is left alone for [LEFT_ALONE] then, or until [askAgain], and never refuses more than [MOST_REFUSALS] requests in [REFUSALS_TIME]: a proxy may well
 * ban whoever it refuses more often. What is asked meanwhile fails here, and is told for how long. As long as nobody knows who answers, requests go one after the other.
 *
 * A storage that is down, or a proxy that says so of it, is none of this: whoever asks waits on its own.
 */
class StoragePace(private val time: TimeSource = TimeSource.Monotonic) {
    /** When something else than the storage answered, the oldest first. */
    private val refusals = ArrayDeque<TimeMark>()
    private var closedSince: TimeMark? = null

    /** The last answer was that of the storage. */
    private var isKnown = false

    /** The last answer was that of something else. */
    private var isRefused = false
    private var underWay = 0

    /** Another number each time that something above changed: read before it is looked at, then waited for. */
    private val changes = MutableStateFlow(0L)

    private val _answersAgain = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Emits once the storage answers after something else did. */
    val answersAgain: SharedFlow<Unit> = _answersAgain.asSharedFlow()

    private fun changed() {
        changes.value++
    }

    /** The user asks, or this device is on another network: the next request is made at once, as far as the refusals of the last minutes allow it. */
    fun askAgain() = synchronized(this) {
        closedSince = null
        changed()
    }

    /** Waits until something may be asked. */
    internal suspend fun awaitOpen() {
        while (true) {
            val (seen, left) = synchronized(this) { changes.value to left() }
            if (left <= Duration.ZERO) return
            withTimeoutOrNull(left) { changes.first { it != seen } }
        }
    }

    /** What [request] gives, once it is its turn. It tells its [Turn] who answered, as soon as it knows. */
    internal suspend fun <T> asking(request: suspend (Turn) -> T): T {
        val turn = begin()
        try {
            return request(turn)
        } finally {
            turn.end()
        }
    }

    private suspend fun begin(): Turn {
        val since = time.markNow()
        while (true) {
            val seen = synchronized(this) {
                left().let { if (it > Duration.ZERO) throw foreign(it) }
                // Each one under way may be one more refusal.
                val room = if (isKnown || since.elapsedNow() >= FIRST_ANSWER) MOST_REFUSALS - refusals.size else 1
                if (underWay < room) {
                    underWay++
                    return Turn()
                }
                changes.value
            }
            withTimeoutOrNull((FIRST_ANSWER - since.elapsedNow()).coerceAtLeast(1.seconds)) { changes.first { it != seen } }
        }
    }

    /** For how long nothing is to be asked. */
    private fun left(): Duration {
        val ofClosing = closedSince?.let { LEFT_ALONE - it.elapsedNow() } ?: Duration.ZERO
        return maxOf(ofRefusals(), ofClosing, Duration.ZERO)
    }

    private fun ofRefusals(): Duration {
        while (refusals.isNotEmpty() && refusals.first().elapsedNow() >= REFUSALS_TIME) refusals.removeFirst()
        return if (refusals.size < MOST_REFUSALS) Duration.ZERO else REFUSALS_TIME - refusals.first().elapsedNow()
    }

    /** In how many seconds the user may ask again, null when that is now: [askAgain] changes nothing of it. */
    internal fun secondsBeforeAnother(): Long? = synchronized(this) { ofRefusals() }.takeIf { it > Duration.ZERO }?.wholeSeconds()

    private fun Duration.wholeSeconds() = (this + 1.seconds - 1.nanoseconds).inWholeSeconds

    private fun foreign(left: Duration) = SyncHttpException(0, "unreachable", retryAfterSeconds = left.wholeSeconds(), isForeign = true)

    /** One request, until somebody answered it. */
    internal inner class Turn {
        private var isOver = false

        private fun over(then: () -> Unit) = synchronized(this@StoragePace) {
            if (isOver) return@synchronized
            isOver = true
            underWay--
            then()
            changed()
        }

        /** The storage did. */
        fun answered() = over {
            isKnown = true
            closedSince = null
            if (isRefused) _answersAgain.tryEmit(Unit)
            isRefused = false
        }

        /** Something else did: it fails as all that is asked from now on. */
        fun refusedByAnother(): Nothing {
            over {
                isKnown = false
                isRefused = true
                time.markNow().let {
                    refusals += it
                    closedSince = it
                }
            }
            throw synchronized(this@StoragePace) { foreign(left()) }
        }

        /** Nobody did, as far as it is known. */
        fun end() = over {}

        /** Looks at who [response] is from, and fails when that is not the storage. */
        suspend fun hear(response: HttpResponse): HttpResponse {
            hear(response.status, response.contentType(), { response.code() }, { response.bodyAsBytes().isNotEmpty() })
            return response
        }

        /** The same of an answer of [status], whose [code] and content are read only when it takes them to tell. */
        suspend fun hear(status: HttpStatusCode, type: ContentType?, code: suspend () -> String?, hasContent: suspend () -> Boolean) {
            when {
                isPage(status, type) -> refusedByAnother()
                status.value in 200..299 || code() != null -> answered()
                isSaidForStorage(status) -> end()
                // The storage gives its reasons, but for what it knows nothing of: it says nothing at all then.
                status.value < 400 || status in NEVER_SILENT || hasContent() -> refusedByAnother()
                else -> answered()
            }
        }
    }

    internal companion object {
        /** Below what has a proxy ban an address: 10 refusals in 10 minutes for the strictest one we know. */
        const val MOST_REFUSALS = 5
        val REFUSALS_TIME = 10.minutes
        val LEFT_ALONE = 15.minutes

        /** Longer than most first answers: past it, the others are not kept waiting for one that a proxy holds back. */
        val FIRST_ANSWER = 5.seconds
        val NEVER_SILENT = setOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)
    }
}

/** What the storage calls its refusal, null when it says nothing of it, or when somebody else answers. */
internal suspend fun HttpResponse.code(): String? = runCatching { codeIn(bodyAsText()) }.getOrNull()

/** The same of the [text] of an answer. */
internal fun codeIn(text: String): String? = runCatching { Json.parseToJsonElement(text).jsonObject["code"]?.jsonPrimitive?.content }.getOrNull()

/** No storage answers with a page, and one that is given in the place of what was asked says so by its type alone. */
private fun isPage(status: HttpStatusCode, type: ContentType?) = status.value in 200..299 && type?.match(ContentType.Text.Html) == true

/** What a proxy says of the storage behind it, or for it: it is away, overloaded, or the proxy takes no more. */
private fun isSaidForStorage(status: HttpStatusCode) =
    status.value >= 500 || status == HttpStatusCode.RequestTimeout || status == HttpStatusCode.PayloadTooLarge || status == HttpStatusCode.TooManyRequests
