package io.github.zimbrel.qorvel.tv.player.media3

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * A panel that counts the streams open at once. Each sends a little of its stream every [PACE_MS], as a slow one does; a stream is
 * open from its request until the app closes its connection. A close is seen a moment after the app made it: a stream counts
 * from [SEEN_CLOSED_MS] after its request. [packets] bytes go each time: by default too few for a picture, which the live sees stall.
 */
internal class CountingPanel(private val stream: ByteArray, private val packets: Int = PACKETS) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val threads = Executors.newCachedThreadPool()
    private val open = AtomicInteger()

    /** When each stream opened and closed, in milliseconds; closed at [Long.MAX_VALUE] while it is open. */
    private val spans: MutableList<LongArray> = Collections.synchronizedList(mutableListOf())
    val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())

    fun openNow() = open.get()

    /** When each stream was asked for, in milliseconds. */
    fun starts(): List<Long> = spans.toList().map { it[0] }

    /** The most streams open at once. */
    fun most(): Int {
        val counted = spans.toList().map { (opened, closed) -> opened + SEEN_CLOSED_MS to closed }.filter { (from, to) -> from < to }
        return counted.maxOfOrNull { (from, _) -> counted.count { (otherFrom, otherTo) -> otherFrom <= from && from < otherTo } } ?: 0
    }

    init {
        threads.execute {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                threads.execute { serve(socket) }
            }
        }
    }

    fun url(path: String) = "http://127.0.0.1:${server.localPort}$path"

    private fun serve(socket: Socket) {
        socket.use { serveOn(it) }
    }

    private fun serveOn(socket: Socket) {
        val input = socket.getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(input.read().takeIf { it >= 0 }?.toChar() ?: return)
        open.incrementAndGet()
        val span = longArrayOf(System.nanoTime() / 1_000_000, Long.MAX_VALUE)
        spans += span
        asked += head.lineSequence().first().split(' ')[1]
        val closed = AtomicBoolean()
        fun closeOnce() {
            if (closed.compareAndSet(false, true)) {
                span[1] = System.nanoTime() / 1_000_000
                open.decrementAndGet()
            }
        }
        threads.execute {
            try {
                while (input.read() >= 0) Unit
            } catch (_: IOException) {
            }
            closeOnce()
        }
        try {
            val output = socket.getOutputStream()
            output.write("HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nConnection: close\r\n\r\n".toByteArray())
            output.write(stream, 0, minOf(FIRST_BYTES, stream.size))
            output.flush()
            var at = minOf(FIRST_BYTES, stream.size) % stream.size
            while (!closed.get()) {
                Thread.sleep(PACE_MS)
                val end = minOf(at + packets, stream.size)
                output.write(stream, at, end - at)
                output.flush()
                at = if (end == stream.size) 0 else end
            }
        } catch (_: IOException) {
        } finally {
            closeOnce()
        }
    }

    override fun close() {
        server.close()
        threads.shutdownNow()
    }

    companion object {
        /** Enough each [PACE_MS] for the live never to see the stream stall on its bytes: 12 KB a second. */
        const val STEADY_PACKETS = 188 * 64

        private const val FIRST_BYTES = 188 * 64
        private const val PACKETS = 188 * 8
        private const val PACE_MS = 1_000L

        /** Longer than a closed connection takes to be seen closed, far shorter than [PACE_MS]. */
        private const val SEEN_CLOSED_MS = 50L
    }
}
