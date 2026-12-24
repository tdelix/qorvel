package io.github.zimbrel.qorvel.tv.player.media3

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Collections

/** The calls of the streams not done yet, their body included, to cancel as the item is left. */
internal open class OpenCalls : EventListener() {
    private val open: MutableSet<Call> = Collections.synchronizedSet(mutableSetOf())

    fun add(call: Call) {
        open += call
    }

    /** Closes their connections: a read waiting on them fails at once. */
    fun cancelAll() = synchronized(open) { open.toList().also { open.clear() } }.forEach(Call::cancel)

    override fun callEnd(call: Call) {
        open -= call
    }

    override fun callFailed(call: Call, ioe: IOException) {
        open -= call
    }
}

/**
 * Set on a request that is to go through the connection of the one before, or not at all: its server may have closed it without a word.
 * Once answered, it may be sent elsewhere as any other.
 */
internal class OnlyReused {
    @Volatile
    var isAnswered = false

    /** The connection was no longer there: nothing was asked on another one. */
    @Volatile
    var isGone = false
}

/**
 * The calls that go through the one connection [pool] keeps. It is closed before another one opens, whatever for (a redirection to another
 * server, a server that closed it): never two at once.
 */
internal class CallsOnOneConnection(private val pool: ConnectionPool) : OpenCalls() {
    override fun dnsStart(call: Call, domainName: String) = pool.evictAll()

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        pool.evictAll()
        val reuse = call.request().tag(OnlyReused::class.java) ?: return
        if (reuse.isAnswered) return
        reuse.isGone = true
        // OkHttp looks at it before it opens the socket.
        call.cancel()
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        call.request().tag(OnlyReused::class.java)?.isAnswered = true
    }
}
