package io.github.zimbrel.qorvel.core.net

import io.ktor.http.Url
import kotlinx.coroutines.delay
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

/**
 * Spares each server a burst, whatever asks it: [atOnce] requests at a time, started [spacing] apart. A panel may bar an
 * account for a burst it watches for. Once a server answered a status of failure, the requests that can do without it are
 * not sent to it for [rest]: they fail with [NetException.Resting]. Not for a 401, a portal's way to ask for a new token, nor
 * for a 404, a file it does not have: neither refuses the app.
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

    private class Host(atOnce: Int) {
        val turns = Semaphore(atOnce)
        val starts = Mutex()
        var next: ComparableTimeMark? = null

        @Volatile
        var restsUntil: ComparableTimeMark? = null
    }

    private val guard = Mutex()
    private val hosts = HashMap<String, Host>()

    /** Runs [block], a request to the server of [url], in its turn. [optional] fails at once while the server rests. */
    internal suspend fun <T> turn(url: Url, optional: Boolean, block: suspend () -> T): T {
        val host = hostOf(url.host, url.port)
        if (optional && host.isResting()) throw NetException.Resting()
        return host.turns.withPermit {
            // The rest may have begun while this one waited.
            if (optional && host.isResting()) throw NetException.Resting()
            host.waitForStart()
            block()
        }
    }

    /**
     * Waits for the start of a stream from [host] on [port], [spacing] after the last request to it began. A stream is
     * needed, rest or not, and holds no turn: it lasts as long as it is watched.
     */
    suspend fun spaced(host: String, port: Int) = hostOf(host, port).waitForStart()

    /** The server of [url] answered [status], one of failure. */
    internal suspend fun failed(url: Url, status: Int) = failed(url.host, url.port, status)

    /** [host] on [port] answered [status], one of failure. */
    suspend fun failed(host: String, port: Int, status: Int) {
        if (status !in NO_REFUSALS) hostOf(host, port).restsUntil = time.markNow() + rest
    }

    /** Whether the optional requests to [host] on [port] are held back. */
    suspend fun resting(host: String, port: Int): Boolean = hostOf(host, port).isResting()

    private suspend fun Host.waitForStart() = starts.withLock {
        next?.let { next -> (-next.elapsedNow()).takeIf { it.isPositive() }?.let { delay(it) } }
        next = time.markNow() + spacing
    }

    private fun Host.isResting(): Boolean = restsUntil?.hasNotPassedNow() == true

    private suspend fun hostOf(host: String, port: Int): Host = guard.withLock { hosts.getOrPut("${host.lowercase()}:$port") { Host(atOnce) } }

    companion object {
        /** Requests to one server at a time. */
        const val AT_ONCE = 2

        /** Between the starts of two requests to one server: four a second at most. */
        val SPACING = 250.milliseconds

        /** Without an optional request to a server once it answered a failure. */
        val REST = 5.minutes

        private val NO_REFUSALS = setOf(401, 404)
    }
}
