package io.github.zimbrel.qorvel.teststreams

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * A relay in front of the server on [port] that sees each connection of the client as the server's panel counts them: open from
 * its first byte, closed once the client closes it, whether a request is under way or the connection waits idle for the next one.
 */
class WatchedConnections(private val port: Int) : AutoCloseable {
    private val server = ServerSocket(0, 50, LOOPBACK)
    private val threads = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    private val sockets: MutableSet<Socket> = Collections.synchronizedSet(mutableSetOf())
    private val open = AtomicInteger()
    private val opened = AtomicInteger()

    /** When each connection opened and closed, in milliseconds; closed at [Long.MAX_VALUE] while it is open. */
    private val spans: MutableList<LongArray> = Collections.synchronizedList(mutableListOf())

    init {
        threads.execute {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                threads.execute { relay(client) }
            }
        }
    }

    fun url(path: String) = "http://127.0.0.1:${server.localPort}$path"

    /** The connections open now. */
    fun openNow() = open.get()

    val diag: MutableList<StringBuffer> = Collections.synchronizedList(mutableListOf())

    /** The connections opened since the start. */
    fun openedSoFar() = opened.get()

    /** The most connections open at once, those closed within [SEEN_CLOSED_MS] of the next one's opening aside. */
    fun most(): Int {
        val counted = spans.toList().map { (from, to) -> from + SEEN_CLOSED_MS to to }.filter { (from, to) -> from < to }
        return counted.maxOfOrNull { (from, _) -> counted.count { (otherFrom, otherTo) -> otherFrom <= from && from < otherTo } } ?: 0
    }

    private fun relay(client: Socket) {
        val upstream = try {
            Socket(LOOPBACK, port)
        } catch (_: IOException) {
            client.close()
            return
        }
        sockets += client
        sockets += upstream
        open.incrementAndGet()
        opened.incrementAndGet()
        val span = longArrayOf(System.nanoTime() / NANOS_PER_MS, Long.MAX_VALUE)
        spans += span
        val told = StringBuffer().append("[" + span[0] % 1000000); diag += told
        val closed = AtomicBoolean()
        fun closeBoth() {
            if (!closed.compareAndSet(false, true)) return
            span[1] = System.nanoTime() / NANOS_PER_MS
            told.append(" CLOSED " + span[1] % 1000000)
            open.decrementAndGet()
            client.close()
            upstream.close()
        }
        threads.execute {
            copy(upstream.getInputStream(), client.getOutputStream())
            closeBoth()
        }
        val tee = object : OutputStream() {
            val up = upstream.getOutputStream()
            override fun write(b: Int) = up.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) { Regex("GET \\S*?(action=\\w+|/[\\w.]+) ?").findAll(String(b, off, len)).forEach { told.append(" " + System.nanoTime() / NANOS_PER_MS % 1000000 + " " + it.value.takeLast(30)) }; up.write(b, off, len) }
            override fun flush() = up.flush()
        }
        copy(client.getInputStream(), tee)
        closeBoth()
    }

    private fun copy(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(BUFFER_SIZE)
        try {
            while (true) {
                val read = from.read(buffer)
                if (read < 0) return
                to.write(buffer, 0, read)
                to.flush()
            }
        } catch (_: IOException) {
            // Either side gone.
        }
    }

    override fun close() {
        server.close()
        synchronized(sockets) { sockets.toList() }.forEach { it.close() }
        threads.shutdownNow()
    }

    private companion object {
        /** Not the loopback address of the system, which on Android is that of IPv6: [url] names this one. */
        val LOOPBACK: InetAddress = InetAddress.getByName("127.0.0.1")
        const val BUFFER_SIZE = 16 * 1024
        const val NANOS_PER_MS = 1_000_000L

        /** Longer than a closed connection takes to be seen closed. */
        const val SEEN_CLOSED_MS = 50L
    }
}
