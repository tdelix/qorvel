package io.github.zimbrel.qorvel.core.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.SendCountExceedException
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.compression.appliedDecoders
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLParserException
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.isSecure
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import io.ktor.network.sockets.SocketTimeoutException
import io.ktor.util.GZipEncoder
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ClosedByteChannelException
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.cancel
import io.ktor.utils.io.discard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration

/**
 * HTTP client shared by the source and guide readers: bodies are handed out as a stream,
 * never loaded whole in memory.
 *
 * One instance per app. [close] releases the Ktor client only: the engine is never closed here,
 * as on Android it shares the OkHttp dispatcher used by the player.
 *
 * @param ioContext context the request, the decoding and the consumer run on (the I/O dispatcher
 *   in the app, a test dispatcher in tests): callers may call [get] from the main thread.
 * @param inFront whether the app is in front: behind another app, no request starts, and one under way stops with
 *   [NetException.Behind]. Another app may use the same account meanwhile.
 * @param pacer spares each server a burst; the app's one, shared with its player.
 */
class NetClient(
    engine: HttpClientEngine,
    private val config: NetConfig,
    private val ioContext: CoroutineContext,
    private val inFront: StateFlow<Boolean> = ALWAYS_IN_FRONT,
    private val pacer: HostPacer = HostPacer(),
) : AutoCloseable {

    init {
        // A Job here would detach requests from the caller's cancellation.
        require(ioContext[Job] == null) { "ioContext must not carry a Job" }
    }

    /** Stops the requests under way when the app goes behind another. */
    private val watcher = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val http = client(engine) {
        install(ContentEncoding) { gzip() }
    }

    /** Leaves the bodies as they are sent: asked for so that the engine does not decode them either. */
    private val asSent = client(engine) {
        defaultRequest { header(HttpHeaders.AcceptEncoding, "gzip") }
    }

    private fun client(engine: HttpClientEngine, more: HttpClientConfig<*>.() -> Unit) = HttpClient(engine) {
        expectSuccess = false
        // Followed here, host checked at each hop: Ktor would carry the request's headers to any host.
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = config.connectTimeout.inWholeMilliseconds
            socketTimeoutMillis = config.readTimeout.inWholeMilliseconds
            requestTimeoutMillis = config.requestTimeout.inWholeMilliseconds
        }
        more()
    }

    /** User-Agent sent when a request does not set its own. */
    val defaultUserAgent: String get() = config.userAgent

    /**
     * GETs [url] and passes the decoded body to [consume] while it arrives, on [ioContext].
     * [headers] are set on the request as given; their values (a portal token, a cookie) may be
     * secrets and never appear in a failure.
     * Redirects are followed within the same origin only (scheme, host and effective port), [headers]
     * included; a redirect to another origin fails with [NetException.CrossHostRedirect] before any
     * request reaches it, so a cookie or a token never leaves the origin it was meant for. An absolute
     * `Location` never keeps the userinfo of the current address. A redirect from http port 80 to
     * https port 443 of the same host counts as the same origin. A redirect from https to http is
     * not followed. [allowCrossHostRedirects] lets a request without [headers] (a public download, its
     * User-Agent only) follow a redirect to another origin; asking it with headers fails with an
     * [IllegalArgumentException] before any request.
     * Requests to one server are paced (see [HostPacer]); one of a [kind] the caller can do without (a programme, a logo) is not
     * sent to a server that refused such a request a moment ago, and fails with [NetException.Resting].
     * [limit] bounds each request from its start, without the wait for its turn or for the app to be in front: past it, the call
     * fails with a [NetException.RequestTimeout].
     * Fails with a [NetException] on a timeout, a redirect loop, a status outside 2xx, an invalid
     * address or any other client or transport failure. What [consume] throws reaches the caller
     * unchanged, except a transport failure of the body read inside it, translated like any other.
     * A cancellation of the caller always stays a cancellation. A body cut short (connection
     * closed, read timeout) never reads as finished: the read inside [consume] fails with a
     * [NetException], so a consumer reading to the end never takes a truncated body for a whole one.
     */
    suspend fun <T> get(
        url: String,
        userAgent: String? = null,
        headers: Map<String, String> = emptyMap(),
        allowCrossHostRedirects: Boolean = false,
        kind: RequestKind = RequestKind.NEEDED,
        limit: Duration? = null,
        consume: suspend (ByteReadChannel) -> T,
    ): T = when (val answer = request(url, Validators.NONE, userAgent, headers, allowCrossHostRedirects, kind, limit) { consumeDecoded(it, consume) }) {
        is Step.Done -> answer.value
        Step.Unchanged -> error("nothing was known")
    }

    /**
     * One more request of [kind] may go to the server of [url], although it refused one a moment ago: the viewer asks for it by a key. A
     * server that is left alone for the others too still is.
     */
    suspend fun allowAgain(url: String, kind: RequestKind) = pacer.allowAgain(Url(url), kind)

    /**
     * As [get], but tells the server what is [known] of this address, from an earlier answer: null, and nothing to
     * consume, when it answers that nothing changed. Such an answer is a [NetException.HttpStatus] when nothing was known.
     *
     * What is said of one address says nothing of another: past a redirect, the https form of the same address aside,
     * the body is asked for whole, and comes without validators. A server that redirects is thus never asked less.
     */
    suspend fun <T> getIfChanged(
        url: String,
        known: Validators,
        userAgent: String? = null,
        headers: Map<String, String> = emptyMap(),
        allowCrossHostRedirects: Boolean = false,
        kind: RequestKind = RequestKind.NEEDED,
        consume: suspend (ByteReadChannel) -> T,
    ): Fetched<T>? = request(url, known, userAgent, headers, allowCrossHostRedirects, kind, limit = null) { consumeDecoded(it, consume) }.fetched()

    /**
     * As [getIfChanged], the body handed out as it is sent: compressed when the server compresses it, or when the file itself is an archive.
     * With it goes the length the server announced, null when it told none.
     */
    suspend fun <T> getAsSentIfChanged(
        url: String,
        known: Validators,
        allowCrossHostRedirects: Boolean = false,
        consume: suspend (body: ByteReadChannel, length: Long?) -> T,
    ): Fetched<T>? = request(url, known, null, emptyMap(), allowCrossHostRedirects, RequestKind.NEEDED, limit = null, asSent) { response ->
        consumeMarked(CutAwareChannel(response.bodyAsChannel())) { consume(it, response.contentLength()) }
    }.fetched()

    private fun <T> Step.End<T>.fetched(): Fetched<T>? = when (this) {
        is Step.Done -> Fetched(value, validators)
        Step.Unchanged -> null
    }

    /**
     * Runs [block], which goes on with what a server gave and asks it nothing more, as long as the app is in front: behind another, it stops
     * with a [NetException.Behind], as a request does.
     */
    suspend fun <T> stoppedBehind(block: suspend () -> T): T = try {
        coroutineScope { whileInFront(block) }
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        if (e.causeChain().any { it is WentBehind }) throw NetException.Behind()
        throw e
    }

    private suspend fun <T> request(
        url: String,
        known: Validators,
        userAgent: String?,
        headers: Map<String, String>,
        allowCrossHostRedirects: Boolean,
        kind: RequestKind,
        limit: Duration?,
        client: HttpClient = http,
        consume: suspend (HttpResponse) -> T,
    ): Step.End<T> {
        require(!allowCrossHostRedirects || headers.isEmpty()) { "cross-host redirects only without request headers" }
        inFront.first { it }
        // Translated and refused outside withContext: crossing it may copy an exception (stack trace
        // recovery, the original then chained as cause), and the consumer's own failure must reach
        // the caller as the very same instance.
        return translateFailures {
            var target = Url(url)
            var isAsked = true
            repeat(MAX_REDIRECTS + 1) {
                val step = pacer.turn(target, kind) {
                    within(limit) {
                        withContext(ioContext) { whileInFront { send(client, target, userAgent, headers, known.takeIf { isAsked }, kind, consume) } }
                    }
                }
                val next = when (step) {
                    is Step.End -> return@translateFailures step
                    is Step.Follow -> step.to
                    is Step.CrossHost -> if (allowCrossHostRedirects) step.to else throw NetException.CrossHostRedirect()
                }
                isAsked = isAsked && next.isHttpsFormOf(target)
                target = next
            }
            throw NetException.TooManyRedirects()
        }
    }

    private suspend fun <T : Any> within(limit: Duration?, block: suspend () -> T): T =
        if (limit == null) block() else withTimeoutOrNull(limit) { block() } ?: throw NetException.RequestTimeout()

    /** Runs [block] in this coroutine, which is cancelled if the app goes behind another meanwhile. */
    private suspend fun <T> whileInFront(block: suspend () -> T): T {
        val request = currentCoroutineContext().job
        val watch = watcher.launch(start = CoroutineStart.UNDISPATCHED) {
            inFront.first { !it }
            request.cancel(WentBehind())
        }
        return try {
            block()
        } finally {
            watch.cancel()
        }
    }

    /** Releases the Ktor client; the shared engine stays open. Later requests fail with a [NetException]. */
    override fun close() {
        watcher.cancel()
        http.close()
        asSent.close()
    }

    // One hop: the body is consumed here, a redirect is only reported. [known] is null once the address is no longer the one asked for.
    private suspend fun <T> send(
        client: HttpClient,
        target: Url,
        userAgent: String?,
        headers: Map<String, String>,
        known: Validators?,
        kind: RequestKind,
        consume: suspend (HttpResponse) -> T,
    ): Step<T> =
        client.prepareGet(target) {
            header(HttpHeaders.UserAgent, userAgent ?: config.userAgent)
            headers.forEach { (name, value) -> header(name, value) }
            known?.etag?.let { header(HttpHeaders.IfNoneMatch, it) }
            known?.lastModified?.let { header(HttpHeaders.IfModifiedSince, it) }
        }.execute { response ->
            response.redirectStep(target)?.let {
                response.discardShortBody()
                return@execute it
            }
            if (response.status == HttpStatusCode.NotModified && known?.isEmpty == false) return@execute Step.Unchanged
            if (!response.status.isSuccess()) {
                response.discardShortBody()
                pacer.failed(target, response.status.value, kind)
                throw NetException.HttpStatus(response.status.value)
            }
            Step.Done(consume(response), if (known == null) Validators.NONE else response.validators())
        }

    /**
     * Reads to its end the body of an answer that is not handed out, a redirect or a failure, when it is short: its connection then
     * serves the next request, the next hop of a redirect first. Left unread, the engine closes the connection with the answer, and
     * the next request opens another one. A longer body is left past [MAX_DISCARDED], and its connection closed: it is not worth its
     * reading. A failure of the read changes nothing of the answer; a cancellation of the caller stays one.
     */
    @OptIn(InternalAPI::class)
    private suspend fun HttpResponse.discardShortBody() {
        try {
            rawContent.discard(MAX_DISCARDED)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
        }
    }

    private fun HttpResponse.validators() =
        Validators(headers[HttpHeaders.ETag]?.takeIf(::canBeSentBack), headers[HttpHeaders.LastModified]?.takeIf(::canBeSentBack))

    /** A request refuses any other character, its failure quoting the value, and a server a header too long. */
    private fun canBeSentBack(value: String) = value.length in 1..MAX_VALIDATOR_LENGTH && value.all { it in ' '..'~' }

    // The redirect to follow or refuse, or null when this answer is the one to read.
    private fun HttpResponse.redirectStep(current: Url): Step<Nothing>? {
        if (status.value !in REDIRECT_CODES) return null
        val location = headers[HttpHeaders.Location] ?: return null
        val next = redirectTarget(current, location)
        // Same refusal as Ktor's own redirects: the status then reads as a failure.
        if (current.protocol.isSecure() && !next.protocol.isSecure()) return null
        // The https form of the same host (80 to 443) stays with it: its headers may follow.
        if (!next.sameOrigin(current) && !next.isHttpsUpgradeOf(current)) return Step.CrossHost(next)
        return Step.Follow(next)
    }

    private sealed interface Step<out T> {
        /** The answer to what was asked. */
        sealed interface End<out T> : Step<T>
        class Done<T>(val value: T, val validators: Validators) : End<T>
        data object Unchanged : End<Nothing>
        class Follow(val to: Url) : Step<Nothing>
        class CrossHost(val to: Url) : Step<Nothing>
    }

    private suspend fun <T> consumeDecoded(response: HttpResponse, consume: suspend (ByteReadChannel) -> T): T {
        val body = CutAwareChannel(response.bodyAsChannel())
        // ContentEncoding already decoded a gzip transfer and dropped its header: decode only once.
        val gzFile = response.call.request.url.encodedPath.endsWith(".gz") && "gzip" !in response.appliedDecoders
        if (!gzFile) return consumeMarked(body, consume)
        // The decoder is a coroutine of this scope: cancel it once the consumer is done, even early.
        return coroutineScope {
            val decoded = CutAwareChannel(GZipEncoder.decode(body, coroutineContext))
            try {
                consumeMarked(decoded, consume)
            } finally {
                decoded.cancel()
            }
        }
    }

    // Marks what the consumer threw, its own cancellations included (a withTimeout of its own), so
    // that they reach the caller unchanged and are never read as a cancellation from the client.
    private suspend fun <T> consumeMarked(channel: ByteReadChannel, consume: suspend (ByteReadChannel) -> T): T =
        try {
            consume(channel)
        } catch (e: Exception) {
            throw ConsumerFailure(e)
        }

    private suspend inline fun <T> translateFailures(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        // The caller's own cancellation goes on; one coming from the client (closed) is a failure.
        currentCoroutineContext().ensureActive()
        if (e.causeChain().any { it is WentBehind }) throw NetException.Behind()
        throw NetException.Unexpected(e::class.simpleName ?: "CancellationException")
    } catch (e: NetException) {
        throw e
    } catch (e: ConsumerFailure) {
        // A read from the body fails inside the consumer too: only the engine's failures are translated.
        // A cancelled caller may see the engine fail the pending read first: its cancellation wins.
        currentCoroutineContext().ensureActive()
        val original = e.original
        throw original.toNetException(engineOnly = true) ?: original
    } catch (_: URLParserException) {
        throw NetException.InvalidAddress()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        // Unknown failures may quote the address too: only their class name is kept.
        throw e.toNetException(engineOnly = false) ?: NetException.Unexpected(e::class.simpleName ?: "Exception")
    }

    private class ConsumerFailure(val original: Exception) : Exception()

    /**
     * The body as handed out: a body the engine closed on a failure (connection cut, read timeout)
     * fails the read with a [NetException] instead of ending it. Ktor's channel reads as finished
     * once closed with a cause (`readAvailable` answers -1, the failure kept in `closedCause`), so
     * a consumer reading to the end would take a truncated list for a complete one.
     */
    private class CutAwareChannel(private val body: ByteReadChannel) : ByteReadChannel {
        // Set when the consumer cancels the body itself: what follows is its own doing, not a cut.
        private var cancelledHere = false

        override val closedCause: Throwable? get() = body.closedCause

        // Not finished while closed on a failure: readers then reach readBuffer or awaitContent, which fail.
        override val isClosedForRead: Boolean get() = body.isClosedForRead && cutCause() == null

        @InternalAPI
        override val readBuffer: Source
            get() {
                cutCause()?.let { throw it.cut() }
                return try {
                    body.readBuffer
                } catch (e: Exception) {
                    if (cancelledHere) throw e
                    throw e.cut()
                }
            }

        override suspend fun awaitContent(min: Int): Boolean {
            val more = try {
                body.awaitContent(min)
            } catch (e: Exception) {
                // The caller's cancellation, or a timeout of the consumer's own, stays a cancellation.
                currentCoroutineContext().ensureActive()
                if (cancelledHere) throw e
                throw e.cut()
            }
            cutCause()?.let {
                currentCoroutineContext().ensureActive()
                throw it.cut()
            }
            return more
        }

        override fun cancel(cause: Throwable?) {
            cancelledHere = true
            body.cancel(cause)
        }

        private fun cutCause(): Throwable? = if (cancelledHere) null else body.closedCause

        // The engine's cause quotes the address: only its type survives. A cut whose cause names no
        // transport failure (a bare "Receive failed" cancellation) is still one.
        private fun Throwable.cut(): NetException =
            causeChain().firstNotNullOfOrNull { it as? NetException }
                ?: toNetException(engineOnly = false)
                ?: NetException.Transport(CUT_SHORT)
    }

    private companion object {
        const val CUT_SHORT = "IncompleteBody"

        // As many hops as Ktor's own redirects allowed (20 sends).
        const val MAX_REDIRECTS = 19

        const val MAX_VALIDATOR_LENGTH = 1024

        /** Far more than a redirect or an error page says, far less than a list or a guide. */
        const val MAX_DISCARDED = 64L * 1024
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

private const val MAX_CAUSE_DEPTH = 8

/** Always in front: a client of tests, or of a process without screens. */
val ALWAYS_IN_FRONT: StateFlow<Boolean> = MutableStateFlow(true)

/** What cancels a request when the app goes behind another. */
private class WentBehind : CancellationException("app behind another")

private fun Throwable.causeChain(): List<Throwable> = generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).toList()

// The engine wraps its failures (a timeout mid-body arrives inside a closed channel), and their
// messages quote the address: the most specific cause decides, and none is kept.
private fun Throwable.toNetException(engineOnly: Boolean): NetException? {
    val chain = causeChain()
    val transport = if (engineOnly) chain.any { it is ClosedByteChannelException } else chain.any { it is IOException }
    return when {
        chain.any { it is HttpRequestTimeoutException } -> NetException.RequestTimeout()
        chain.any { it is ConnectTimeoutException } -> NetException.ConnectTimeout()
        chain.any { it is SocketTimeoutException } -> NetException.ReadTimeout()
        chain.any { it is SendCountExceedException } -> NetException.TooManyRedirects()
        transport -> NetException.Transport(chain.last { it is IOException }::class.simpleName ?: "IOException")
        else -> null
    }
}

/** The address a redirect from [current] to [location] leads to. */
internal fun redirectTarget(current: Url, location: String): Url =
    URLBuilder(current).apply {
        // takeFrom appends the location's query to the current one: cleared first, as Ktor's own
        // redirects do, so the query of a hop (credentials of get.php) never reaches the next one.
        // A fragment-only location keeps the current query (RFC 3986 § 5.2.2).
        if (!location.startsWith("#")) parameters.clear()
        // takeFrom keeps the current userinfo when an absolute location has none: an absolute
        // location names its own authority, the credentials of this one never follow it.
        if (location.isAbsoluteLocation()) {
            user = null
            password = null
        }
        takeFrom(location)
    }.build()

// `scheme:` (RFC 3986 § 3.1) or a network-path reference `//host`.
private fun String.isAbsoluteLocation(): Boolean =
    startsWith("//") || ABSOLUTE_LOCATION.containsMatchIn(this)

private val ABSOLUTE_LOCATION = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

/** Same origin as [other]: same scheme, host (case ignored) and effective port. */
internal fun Url.sameOrigin(other: Url): Boolean =
    protocol.name.equals(other.protocol.name, ignoreCase = true) &&
        host.equals(other.host, ignoreCase = true) &&
        port == other.port

/** Whether this address is the https form, port 443, of [current] on http port 80, same host. */
internal fun Url.isHttpsUpgradeOf(current: Url): Boolean =
    protocol.name.equals("https", ignoreCase = true) && port == HTTPS_PORT &&
        current.protocol.name.equals("http", ignoreCase = true) && current.port == HTTP_PORT &&
        host.equals(current.host, ignoreCase = true)

/** Whether this address is [current] in https: the same file. */
internal fun Url.isHttpsFormOf(current: Url): Boolean = isHttpsUpgradeOf(current) && encodedPathAndQuery == current.encodedPathAndQuery

private const val HTTP_PORT = 80
private const val HTTPS_PORT = 443
