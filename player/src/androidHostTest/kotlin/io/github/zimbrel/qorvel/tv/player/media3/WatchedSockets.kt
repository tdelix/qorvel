package io.github.zimbrel.qorvel.tv.player.media3

import java.io.FilterInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory

/**
 * The sockets of a client as it opens and closes them itself, in their exact order: open from before it connects until its closing returned.
 * What a relay sees comes a little later, and needs a tolerance.
 */
internal class WatchedSockets : SocketFactory() {
    private val open = AtomicInteger()
    private val opened = AtomicInteger()
    private val most = AtomicInteger()
    private val received = AtomicLong()

    fun openNow() = open.get()

    fun openedSoFar() = opened.get()

    /** The most open at once, without any tolerance. */
    fun most() = most.get()

    /** The bytes read so far. */
    fun received() = received.get()

    override fun createSocket(): Socket = Watched()

    override fun createSocket(host: String, port: Int): Socket = throw UnsupportedOperationException()

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = throw UnsupportedOperationException()

    override fun createSocket(host: InetAddress, port: Int): Socket = throw UnsupportedOperationException()

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = throw UnsupportedOperationException()

    private inner class Watched : Socket() {
        private val counted = AtomicBoolean()

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            if (counted.compareAndSet(false, true)) {
                opened.incrementAndGet()
                val now = open.incrementAndGet()
                most.accumulateAndGet(now, ::maxOf)
            }
            super.connect(endpoint, timeout)
        }

        override fun getInputStream(): InputStream = object : FilterInputStream(super.getInputStream()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) received.addAndGet(it.toLong()) }
        }

        override fun close() {
            super.close()
            if (counted.compareAndSet(true, false)) open.decrementAndGet()
        }
    }
}
