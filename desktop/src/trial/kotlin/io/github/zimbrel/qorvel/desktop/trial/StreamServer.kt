package io.github.zimbrel.qorvel.desktop.trial

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** One of the files of the trial: [name] in the report, [file] in the folder of the streams, [fps] pictures a second. */
class TrialVideo(val name: String, val file: String, val fps: Int)

/**
 * The streams of the trial, on this computer alone: each file as a TS channel, which comes at the pace it is watched at and never ends, and
 * as an HLS list of segments.
 */
class StreamServer(private val folder: Path) : AutoCloseable {
    private val threads: ExecutorService = Executors.newCachedThreadPool { Thread(it, "streams").apply { isDaemon = true } }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName(LOOPBACK), 0), 0)
    private val streams = HashMap<String, LoopedStream>()
    private val open = AtomicInteger()
    private val most = AtomicInteger()

    /** The answers under way now. */
    val openNow: Int get() = open.get()

    /** The most answers under way at once since the last call. */
    fun mostOpen(): Int = most.getAndSet(open.get())

    init {
        server.executor = threads
        server.createContext("/", ::answer)
        server.start()
    }

    fun ts(video: TrialVideo) = "$origin/${video.file}/live.ts"

    fun hls(video: TrialVideo) = "$origin/${video.file}/index.m3u8"

    private val origin get() = "http://$LOOPBACK:${server.address.port}"

    private fun stream(file: String): LoopedStream? = synchronized(streams) {
        streams[file] ?: folder.resolve(file).takeIf { FILE.matches(file) && Files.isRegularFile(it) }
            ?.let { LoopedStream(Files.readAllBytes(it), LOOP_TICKS) }?.also { streams[file] = it }
    }

    private fun answer(exchange: HttpExchange) {
        most.accumulateAndGet(open.incrementAndGet(), ::maxOf)
        try {
            exchange.use {
                val parts = exchange.requestURI.path.removePrefix("/").split('/')
                val stream = if (parts.size == 2) stream(parts.first()) else null
                val name = parts.last()
                when {
                    stream == null -> exchange.sendResponseHeaders(404, -1)
                    name == LIVE -> exchange.live(stream)
                    name == "index.m3u8" -> exchange.give("application/vnd.apple.mpegurl", playlist().toByteArray())
                    else -> name.removePrefix(SEGMENT).removeSuffix(".ts").toIntOrNull()?.let { exchange.give(TS, stream.loop(it)) }
                        ?: exchange.sendResponseHeaders(404, -1)
                }
            }
        } catch (_: IOException) {
            // The player left.
        } catch (_: InterruptedException) {
            // The trial is over.
        } finally {
            open.decrementAndGet()
        }
    }

    private fun HttpExchange.give(type: String, bytes: ByteArray) {
        head(type, bytes.size.toLong())
        responseBody.write(bytes)
    }

    private fun HttpExchange.head(type: String, length: Long) {
        responseHeaders.add("Content-Type", type)
        // Each stream its own connection: the count of those open is then that of the answers.
        responseHeaders.add("Connection", "close")
        sendResponseHeaders(200, length)
    }

    /** What a player needs to start comes at once, the rest as a channel sends it. */
    private fun HttpExchange.live(stream: LoopedStream) {
        head(TS, 0)
        val start = System.nanoTime()
        val perSecond = stream.bytes / LOOP_SECONDS
        var sent = 0L
        var number = 0
        while (true) {
            val loop = stream.loop(number++)
            for (at in loop.indices step CHUNK) {
                val size = minOf(CHUNK, loop.size - at)
                responseBody.write(loop, at, size)
                responseBody.flush()
                sent += size
                val aheadMs = ((sent / perSecond - AT_ONCE_SECONDS) * 1_000).toLong() - (System.nanoTime() - start) / 1_000_000
                if (aheadMs > 0) Thread.sleep(aheadMs)
            }
        }
    }

    private fun playlist() = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        appendLine("#EXT-X-TARGETDURATION:6")
        appendLine("#EXT-X-MEDIA-SEQUENCE:0")
        appendLine("#EXT-X-PLAYLIST-TYPE:VOD")
        repeat(SEGMENTS) {
            appendLine("#EXTINF:$LOOP_SECONDS,")
            appendLine("$SEGMENT$it.ts")
        }
        appendLine("#EXT-X-ENDLIST")
    }

    override fun close() {
        server.stop(0)
        threads.shutdownNow()
    }

    companion object {
        /** 256 pictures at 50 a second, 128 at 25, and 240 frames of AAC at 48 kHz: the least that ends all together, past 0.64 s. */
        const val LOOP_SECONDS = 5.12
        const val LOOP_TICKS = 460_800L

        private const val LOOPBACK = "127.0.0.1"
        private const val LIVE = "live.ts"
        private const val SEGMENT = "segment"
        private const val TS = "video/mp2t"
        private const val AT_ONCE_SECONDS = 1.5
        private const val CHUNK = 64 * LoopedStream.PACKET

        /** Five minutes: longer than anyone watches. */
        private const val SEGMENTS = 60
        private val FILE = Regex("[a-z0-9-]+\\.ts")
    }
}
