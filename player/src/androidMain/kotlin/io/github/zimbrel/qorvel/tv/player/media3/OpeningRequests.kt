package io.github.zimbrel.qorvel.tv.player.media3

import io.github.zimbrel.qorvel.core.net.HostPacer
import okhttp3.ConnectionPool
import java.util.concurrent.Executor

/**
 * The requests an item opens with: a channel over HLS asks for a list, often for the one of a quality it names, then for a first segment,
 * and shows nothing until that one. When [isOpening], they go one at a time through the one connection of [pool], up to [AT_MOST] in all,
 * and those after the first need not wait as long as it stays open: a panel sees no connection closed then another opened. The first segment
 * is the last of them. That connection is then closed, as it is by any failure, by [over] and before any other request, one to another
 * server included: that one follows nothing there, and may in turn be followed.
 *
 * Kept for the next request, it holds the turn of the play, which [leave] gives back: no other stream opens beside it.
 *
 * @param later runs what closes it off the main thread, where a secure one cannot be closed.
 */
internal class OpeningRequests(isOpening: Boolean, private val pool: ConnectionPool, private val later: Executor, private val leave: () -> Unit) {
    /** How a request goes. */
    enum class Way {
        /** On a connection of its own, at the usual pace. */
        ALONE,

        /** At the usual pace too, its connection being kept for the next one. */
        KEPT,

        /** Through the connection of the one before, at once. */
        FOLLOWS,
    }

    val token = HostPacer.Opening()

    /** What the request that goes through the connection of the one before may do; null for any other one. */
    @Volatile
    var reuse: OnlyReused? = null

    private var left = if (isOpening) AT_MOST else 0

    /** Whether a request to come may go through the connection of another. */
    val isGoing: Boolean get() = synchronized(this) { left > 0 }

    private var underWay = 0

    /** The server the connection kept is to: that of the last answer, whatever it redirected from. */
    private var server: String? = null

    /** Whether a connection is kept, no request being under way. */
    private var isHeld = false

    /** A request to [server] that has its turn begins, for a list or not. Each is followed by one [ends]. */
    fun begins(isList: Boolean, server: String?): Way {
        val wasHeld: Boolean
        val way: Way
        synchronized(this) {
            wasHeld = isHeld
            isHeld = false
            way = when {
                left == 0 || underWay > 0 -> Way.ALONE
                wasHeld && server == this.server && pool.idleConnectionCount() > 0 -> Way.FOLLOWS
                else -> Way.KEPT
            }
            underWay++
            left = if (isList && way != Way.ALONE) left - 1 else 0
        }
        // Before what this one may wait for, not once it opens another.
        if (way != Way.FOLLOWS) pool.evictAll()
        if (wasHeld) leave()
        return way
    }

    /** The request under way was answered by [server]. */
    fun answeredBy(server: String?) = synchronized(this) { this.server = server }

    /** A request is over: whether its connection is kept, with its turn. */
    fun ends(): Boolean {
        val isKept = synchronized(this) {
            underWay--
            isHeld = left > 0 && underWay == 0 && pool.idleConnectionCount() > 0
            isHeld
        }
        if (!isKept) pool.evictAll()
        return isKept
    }

    /** Nothing more goes through the connection: the item is left, or a request failed. That of a request under way is closed as it ends. */
    fun over() {
        val wasHeld = synchronized(this) {
            left = 0
            isHeld.also { isHeld = false }
        }
        if (wasHeld) {
            later.execute {
                pool.evictAll()
                leave()
            }
        }
    }

    companion object {
        /** The list of the channel, that of a quality, a segment. */
        const val AT_MOST = 3
    }
}
