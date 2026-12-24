package io.github.zimbrel.qorvel.core.net

import io.ktor.http.Url
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.concurrent.Volatile
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/** How much the app needs a request, which decides what the refusals of its server hold back. */
enum class RequestKind {
    /** Always sent. */
    NEEDED,

    /** The app can do without it for a while: a programme, a catalogue. */
    OPTIONAL,

    /** What is told of one movie, for its sheet: a panel may fail for that movie alone. */
    DETAILS,

    /** The same for a movie the remote only rests on: of all, the one that matters the least. */
    BROWSED,

    /** A logo, a poster: many of them, none worth anything else. */
    PICTURE,
}

/**
 * Spares each server a burst, whatever asks it: [atOnce] requests at a time, started [spacing] apart. A panel may bar an
 * account for a burst it watches for. One picture at a time, and one request for details: the other places are for what the app needs.
 *
 * Once a server refused a request, those that can do without it are not sent to it for [rest]: they fail with
 * [NetException.Resting]. Not for a 401, a portal's way to ask for a new token, nor for a 404, a file it does not have: neither
 * refuses the app. A refused picture holds back the pictures alone, as a panel may only guard its images, and refused details the details
 * alone, unless the server says it is asked too much; those of a movie that is only browsed hold back no sheet. The next request of another kind then goes alone, the others waiting for its
 * answer: were the account refused, the server would see no more than that one before it is left alone.
 *
 * One for the whole app: the requests of [NetClient] and the streams of the player share it.
 */
class HostPacer internal constructor(
    private val atOnce: Int,
    private val spacing: Duration,
    private val rest: Duration,
    private val time: TimeSource.WithComparableMarks,
) {
    constructor() : this(AT_ONCE, SPACING, REST, TimeSource.Monotonic)

    /** The first requests of one stream, of which at most two follow another. */
    class Opening

    /** A kind whose refusals say little of the server. */
    private class Aside {
        val turns = Semaphore(1)

        @Volatile
        var restsUntil: ComparableTimeMark? = null
    }

    private class Host(atOnce: Int) {
        val turns = Semaphore(atOnce)
        val asides = mapOf(RequestKind.PICTURE to Aside(), RequestKind.DETAILS to Aside(), RequestKind.BROWSED to Aside())
        val starts = Mutex()
        var next: ComparableTimeMark? = null

        /** The last opening whose requests followed one another, and when the last of them started. */
        var opening: Opening? = null
        var followed: ComparableTimeMark? = null

        /** Those about to start: each goes before any request. */
        val streams = MutableStateFlow(0)

        @Volatile
        var restsUntil: ComparableTimeMark? = null

        /** The kind that was refused alone, for as long as nothing but a picture answered since: the server may refuse all the others. */
        @Volatile
        var doubtedFor: RequestKind? = null
        val refusals = Mutex()
        val trial = Mutex()

        fun holdsBack(kind: RequestKind): Boolean = kind != RequestKind.NEEDED &&
            // Whoever refuses a sheet refuses the same request for less.
            (restsUntil.isAhead() || asides[kind]?.restsUntil.isAhead() || kind == RequestKind.BROWSED && asides[RequestKind.DETAILS]?.restsUntil.isAhead())

        private fun ComparableTimeMark?.isAhead() = this?.hasNotPassedNow() == true
    }

    private val guard = Mutex()
    private val hosts = HashMap<String, Host>()

    /** The [servers] a play was asked of: a list may be on one, its segments on another. [isReplaced] once another play opens, before it asks. */
    private class Played(val servers: Set<String>, val isReplaced: Boolean = false)

    private val streaming = MutableStateFlow(Played(emptySet()))

    /** Whether the last play was asked of [host], whatever the port: a panel may count the connections to all of them together. */
    fun isStreaming(host: String): Boolean = host.asServer() in streaming.value.servers

    /**
     * Another play opens, those before being closed: the first server it is asked of replaces theirs. Known until then, as it is often the
     * same: a request to it that ends meanwhile would leave its connection beside the stream.
     */
    fun startsAnotherPlay() {
        streaming.update { Played(it.servers, isReplaced = true) }
    }

    /**
     * The play under way was redirected to [host], which counts from now on among its servers, until the next play asks. Whether it was not
     * one of them already.
     */
    fun alsoStreamsFrom(host: String): Boolean {
        val server = host.asServer()
        return server !in streaming.getAndUpdate { if (server in it.servers) it else Played(it.servers + server, it.isReplaced) }.servers
    }

    /** An address of its own (IPv6) comes with its brackets or not. */
    private fun String.asServer() = lowercase().removeSurrounding("[", "]")

    /** Runs [block], a request to the server of [url], in its turn. It fails at once while the server rests from its [kind]. */
    internal suspend fun <T : Any> turn(url: Url, kind: RequestKind, block: suspend () -> T): T {
        val host = hostOf(url.host, url.port)
        if (host.holdsBack(kind)) throw NetException.Resting()
        return host.asides[kind]?.turns?.withPermit { host.aloneIfDoubted(kind, block) } ?: host.aloneIfDoubted(kind, block)
    }

    private suspend fun <T : Any> Host.aloneIfDoubted(kind: RequestKind, block: suspend () -> T): T =
        inTurn(kind, isAlone = false, block) ?: trial.withLock { checkNotNull(inTurn(kind, isAlone = true, block)) }

    /** What [block] gives; null, [block] not run, when it has to go alone and does not. */
    private suspend fun <T : Any> Host.inTurn(kind: RequestKind, isAlone: Boolean, block: suspend () -> T): T? = turns.withPermit {
        // A refusal may have come while this one waited, for a place or for its start.
        if (holdsBack(kind)) throw NetException.Resting()
        if (!isAlone && mustGoAlone(kind)) return null
        waitForStart(isStream = false)
        if (holdsBack(kind)) throw NetException.Resting()
        if (!isAlone && mustGoAlone(kind)) return null
        block().also { if (kind != RequestKind.PICTURE) doubtedFor = null }
    }

    private fun Host.mustGoAlone(kind: RequestKind) = kind != RequestKind.NEEDED && doubtedFor.let { it != null && it != kind.doubted }

    /**
     * Waits for the start of a stream from [host] on [port], [spacing] after the last request to it began and before those that
     * wait. A stream is needed, rest or not, and holds no turn: it lasts as long as it is watched.
     *
     * One that [follows] another of the same opening starts at once, what comes after being spaced from it. Not while the server rests from
     * the [RequestKind.OPTIONAL] requests, which a 401, a 404 and the refusals of pictures or of details alone do not make it do. Nor less
     * than [BETWEEN_OPENINGS] after one that followed in another opening: channels gone through fast are asked for at the usual pace.
     *
     * What is counted is what is asked for: a redirection the server answers with makes one more request, which nothing spaces nor counts.
     */
    suspend fun spaced(host: String, port: Int, follows: Opening? = null) {
        // Before the wait: what ends during it would stay beside the stream.
        streaming.update { Played(if (it.isReplaced) setOf(host.asServer()) else it.servers + host.asServer()) }
        val server = hostOf(host, port)
        server.streams.update { it + 1 }
        try {
            server.waitForStart(isStream = true, follows.takeUnless { server.holdsBack(RequestKind.OPTIONAL) })
        } finally {
            server.streams.update { it - 1 }
        }
    }

    /** Whether a request of [opening] to [host] on [port] would start at once by following another, as [spaced] says. */
    suspend fun letsFollow(host: String, port: Int, opening: Opening): Boolean {
        val server = hostOf(host, port)
        return !server.holdsBack(RequestKind.OPTIONAL) && server.starts.withLock { server.mayFollow(opening) }
    }

    /** The server of [url] answered [status], one of failure, to a request of [kind]. */
    internal suspend fun failed(url: Url, status: Int, kind: RequestKind) = failed(url.host, url.port, status, kind)

    /** [host] on [port] answered [status], one of failure, to a request of [kind]. */
    suspend fun failed(host: String, port: Int, status: Int, kind: RequestKind = RequestKind.NEEDED) {
        if (status in NO_REFUSALS) return
        val server = hostOf(host, port)
        val until = time.markNow() + rest
        val aside = server.asides[kind].takeIf { status != TOO_MANY_REQUESTS }
        server.refusals.withLock {
            // Refused for a second kind before anything answered: it is the server that refuses.
            if (aside == null || server.doubtedFor.let { it != null && it != kind.doubted }) {
                server.restsUntil = until
            } else {
                aside.restsUntil = until
                server.doubtedFor = kind.doubted
            }
        }
    }

    /** The refusals of [kind] alone by the server of [url] hold back nothing more; its rest from all that can wait stays. */
    internal suspend fun allowAgain(url: Url, kind: RequestKind) {
        val server = hostOf(url.host, url.port)
        server.refusals.withLock { server.asides[kind]?.restsUntil = null }
    }

    /** Whether the optional requests to [host] on [port] are held back. */
    suspend fun resting(host: String, port: Int): Boolean = hostOf(host, port).holdsBack(RequestKind.OPTIONAL)

    private suspend fun Host.waitForStart(isStream: Boolean, follows: Opening? = null) {
        while (true) {
            if (!isStream) streams.first { it == 0 }
            val wait = starts.withLock {
                if (!isStream && streams.value > 0) return@withLock Duration.ZERO
                val left = (next?.let { -it.elapsedNow() } ?: Duration.ZERO).takeIf { it.isPositive() }
                if (left != null) {
                    if (follows == null || !mayFollow(follows)) return@withLock left
                    opening = follows
                    followed = time.markNow()
                }
                next = time.markNow() + spacing
                return
            }
            delay(wait)
        }
    }

    private fun Host.mayFollow(asked: Opening) = asked === opening || followed.let { it == null || it.elapsedNow() >= BETWEEN_OPENINGS }

    private suspend fun hostOf(host: String, port: Int): Host = guard.withLock { hosts.getOrPut("${host.lowercase()}:$port") { Host(atOnce) } }

    /** One request, whether for a sheet or not: refused for both, it says nothing more of the server. */
    private val RequestKind.doubted get() = if (this == RequestKind.BROWSED) RequestKind.DETAILS else this

    companion object {
        /** Requests to one server at a time. */
        const val AT_ONCE = 2

        /** Between the starts of two requests to one server: four a second at most. */
        val SPACING = 250.milliseconds

        /**
         * Between two openings whose requests follow one another. As it is longer than a second, no second holds requests that follow in two of
         * them: four [SPACING] apart and two that follow, a server gets six at the most, redirections aside. The half second more is for the
         * delays of a network.
         */
        val BETWEEN_OPENINGS = 1_500.milliseconds

        /** Without a request that can wait to a server once it answered a failure. */
        val REST = 5.minutes

        private val NO_REFUSALS = setOf(401, 404)
        private const val TOO_MANY_REQUESTS = 429
    }
}
