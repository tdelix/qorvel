package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.core.net.HostPacer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Interceptor
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One stream at a time, app-wide: a panel counts each connection to its streams, and may bar an account that holds two, even for
 * an instant. Each play takes a [ticket]. A connection of it opens only once every connection of the plays before is closed; one
 * of a play that a newer one replaced does not open at all. The connections of one play (a playlist and its segments) go
 * together: the panel counts them as one.
 *
 * @param pacer spaces each stream from the requests to its server, and learns of the statuses of failure it answers.
 * @param longestWait what a connection waits for the one before to close, before it fails instead of opening beside it.
 * @param closeIdle closes the connections the other requests of the app are done with and keep for the next one, which a panel may count
 * beside the stream: called before the first connection of each play, and before the first one to a server the play is redirected to, on
 * the thread that opens it. It is to leave alone those in use, and its failure stops no play.
 */
class StreamGate(
    val pacer: HostPacer = HostPacer(),
    private val longestWait: Duration = LONGEST_WAIT,
    private val closeIdle: () -> Unit = {},
) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var latest = 0L

    /** The last play a connection of which opened. */
    private var entered = 0L

    /** The connections open, by the ticket of their play. */
    private val open = HashMap<Long, Int>()

    /** The plays whose connection may still be open although its owner stopped answering: nothing opens beside them. */
    private val unknown = HashSet<Long>()

    private val unknownNow = MutableStateFlow(false)

    private var stuck = 0

    /** A new play: from now on, the connections of the plays before open no more. */
    fun ticket(): Long = lock.withLock {
        changed.signalAll()
        ++latest
    }

    /**
     * Lets a connection of play [ticket] open, once those of the plays before are closed. Fails with a [ReplacedException] when a
     * newer play replaced it, with a [StillOpenException] when those before outlast [longestWait], with an [InterruptedIOException] when
     * its thread is interrupted.
     * Each call that returns is followed by one to [leave].
     */
    fun enter(ticket: Long) {
        if (!admit(ticket)) return
        var isStopped = true
        try {
            // Out of the lock, which a new play takes on the main thread.
            closeIdle()
            isStopped = false
        } catch (e: Exception) {
            // The streams before are closed all the same: those left idle are no reason to refuse this one. Being stopped is.
            if (e is CancellationException || e is InterruptedException || e is InterruptedIOException) throw e
            isStopped = false
        } finally {
            // Nobody gives back a turn it was not told it has.
            if (isStopped) leave(ticket)
        }
    }

    /** Whether it is the first connection of the play. */
    private fun admit(ticket: Long): Boolean = lock.withLock {
        var left = longestWait.inWholeNanoseconds
        while (true) {
            if (ticket != latest) throw ReplacedException()
            // Nobody will tell it closed: no use to wait.
            if (unknown.any { it != ticket }) throw StillOpenForGoodException()
            if (open.keys.all { it == ticket }) break
            if (left <= 0) throw StillOpenException()
            left = try {
                changed.awaitNanos(left)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException(STILL_OPEN)
            }
        }
        open[ticket] = (open[ticket] ?: 0) + 1
        val isFirst = entered != ticket
        entered = ticket
        // In the lock: another connection of this play may be about to tell its server.
        if (isFirst) pacer.startsAnotherPlay()
        isFirst
    }

    /** The ticket of the last play: every connection opened so far is of a play up to it. */
    val lastTicket: Long get() = lock.withLock { latest }

    /**
     * Waits until no connection of any play up to that of ticket [upTo] is open, of any play at all by default: a portal counts the one still
     * closing with the address it is asked for the next. Fails as [enter] does, rather than ask beside one that stays open.
     */
    fun awaitClosed(upTo: Long = Long.MAX_VALUE): Unit = lock.withLock {
        var left = longestWait.inWholeNanoseconds
        while (open.keys.any { it <= upTo }) {
            if (unknown.any { it <= upTo }) throw StillOpenForGoodException()
            if (left <= 0) throw StillOpenException()
            left = try {
                changed.awaitNanos(left)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException(STILL_OPEN)
            }
        }
    }

    /** A connection of play [ticket] is closed. */
    fun leave(ticket: Long): Unit = lock.withLock {
        val count = open[ticket] ?: return
        if (count > 1) {
            open[ticket] = count - 1
        } else {
            open.remove(ticket)
            unknown -= ticket
            unknownNow.value = unknown.isNotEmpty()
        }
        changed.signalAll()
    }

    /**
     * For the calls of the streams, as a network interceptor: the server a stream is redirected to is one of its own before a connection to
     * it opens, and the connections that wait idle are closed first, as one of them may be to that server.
     */
    val redirects = Interceptor { chain ->
        chain.proceed(chain.request()).also { response ->
            val next = response.header("Location")?.takeIf { response.isRedirect }?.let(response.request.url::resolve)
            if (next != null && pacer.alsoStreamsFrom(next.host)) {
                try {
                    closeIdle()
                } catch (_: RuntimeException) {
                    // No reason to refuse the stream.
                }
            }
        }
    }

    /** A connection of play [ticket] may still be open, and nobody will know: see [StillOpenForGoodException]. */
    fun holdUnknown(ticket: Long): Unit = lock.withLock {
        if (ticket in open) unknown += ticket
        unknownNow.value = unknown.isNotEmpty()
        // What waits for the turn of the plays before has no use for the rest of its wait.
        changed.signalAll()
    }

    /** Whether a connection of any play is open. */
    val hasOpen: Boolean get() = lock.withLock { open.isNotEmpty() }

    /** An engine of libVLC that does not answer was left: its threads and memory stay until the process ends. */
    fun noteStuckEngine(): Unit = lock.withLock { stuck++ }

    /** A stuck engine's stop came back after all: it is no longer counted. */
    fun stuckEngineGone(): Unit = lock.withLock { if (stuck > 0) stuck-- }

    /** How many engines of libVLC were left stuck in this process. */
    val stuckEngines: Int get() = lock.withLock { stuck }

    /** [hasUnknown], as it changes. */
    val isUnknown: StateFlow<Boolean> get() = unknownNow

    /** Whether a connection may be open that nobody will tell is closed: the process alone ends it. */
    val hasUnknown: Boolean get() = lock.withLock { unknown.isNotEmpty() }

    /** The play was replaced by a newer one: its connections open no more. */
    class ReplacedException : IOException(REPLACED)

    /** A connection of a play before outlasted the wait: nothing was opened beside it, and a later try may find it closed. */
    open class StillOpenException(message: String = STILL_OPEN) : IOException(message)

    /** A connection of a play before is not known to be closed and will not be told: nothing opens beside it until the app starts again. */
    class StillOpenForGoodException : StillOpenException(STILL_OPEN_FOR_GOOD)

    private companion object {
        const val STILL_OPEN_FOR_GOOD = "a connection of a stream before may still be open"

        /** Longer than a stream takes to close once its play is replaced. */
        val LONGEST_WAIT = 10.seconds
        const val REPLACED = "stream replaced by another"
        const val STILL_OPEN = "previous stream still open"
    }
}
