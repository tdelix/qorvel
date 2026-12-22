package io.github.zimbrel.qorvel.tv.player.libvlc

import io.github.zimbrel.qorvel.core.sources.ConnectionLimit
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.media3.USER_AGENT
import io.github.zimbrel.qorvel.tv.player.media3.forChannel
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Headers
import okhttp3.Headers.Companion.toHeaders
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Gives libVLC the streams from an address of this device, and asks the real ones itself, over the app's OkHttp. With a network of its
 * own, libVLC would open the next stream beside the one before, send the headers of a channel wherever a redirect or a playlist leads,
 * know no other header than two, say of a failure neither its status nor its cause, and write addresses in the log. Here each connection
 * waits for its turn at [gate], as those of Media3 do, and is closed as the stream is left.
 *
 * The playlists are rewritten for all they name to come this way too. The address changes with each stream and cannot be guessed: any app
 * of the device may ask this one. It listens from the first stream to [close]. [serve], [leave] and [close] are called on one thread.
 *
 * @param retryStep a connection the network cut before its answer is tried again after it, then after twice that; a status never is.
 */
internal class StreamRelay(
    okHttp: OkHttpClient,
    private val defaultUserAgent: String,
    private val gate: StreamGate,
    private val retryStep: Duration = 1.seconds,
) : AutoCloseable {
    // Keeps no connection once done with it: a panel may count an idle one as a second stream.
    private val streams = okHttp.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()
    private val random = SecureRandom()
    private var server: ServerSocket? = null
    private var threads: ExecutorService? = null

    @Volatile private var play: Play? = null

    /**
     * The local address of [item], which replaces the one before; null when it is not over HTTP or has headers HTTP refuses. Its bytes are
     * added to [received]; [onFailure] is called once, on any thread, when it can no longer be read.
     */
    fun serve(item: PlaybackItem, ticket: Long, received: AtomicLong, onFailure: (PlaybackState.Failed) -> Unit): String? {
        leave()
        val url = item.url.toHttpUrlOrNull() ?: return null
        val headers = try {
            item.headers.toHeaders()
        } catch (_: IllegalArgumentException) {
            return null
        }
        val port = listen()
        val token = ByteArray(TOKEN_BYTES).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val next = Play("http://$LOOPBACK:$port", "/$token/", streams.forChannel(item), headers, ticket, received, onFailure)
        play = next
        return next.local(url)
    }

    /** Closes the connections of the stream under way, those to its server first. */
    fun leave() {
        play?.leave()
        play = null
    }

    override fun close() {
        leave()
        server?.close()
        threads?.shutdown()
    }

    /** The port listened to. */
    private fun listen(): Int {
        server?.let { return it.localPort }
        val pool = Executors.newCachedThreadPool { Thread(it, "vlc-relay").apply { isDaemon = true } }
        val listening = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
        server = listening
        threads = pool
        pool.execute {
            while (true) {
                val socket = try {
                    listening.accept()
                } catch (_: IOException) {
                    break
                }
                try {
                    pool.execute { answer(socket) }
                } catch (_: RejectedExecutionException) {
                    // Closed since.
                    socket.close()
                }
            }
        }
        return listening.localPort
    }

    private fun answer(socket: Socket) = try {
        socket.use {
            socket.soTimeout = REQUEST_TIMEOUT_MS
            val request = LocalRequest.read(socket.getInputStream()) ?: return@use
            val asked = play
            val address = asked?.addressAt(request.path)
            if (asked != null && address != null) asked.answer(address, request.range, socket) else socket.getOutputStream().write(head("404 Not Found"))
        }
    } catch (_: IOException) {
        // libVLC gone, or the stream left.
    }

    /** One stream, all it names included: a playlist, its segments, its keys. */
    private inner class Play(
        private val origin: String,
        private val prefix: String,
        private val client: OkHttpClient,
        private val headers: Headers,
        private val ticket: Long,
        private val received: AtomicLong,
        private val onFailure: (PlaybackState.Failed) -> Unit,
    ) {
        private val left = CountDownLatch(1)
        private val calls = mutableSetOf<Call>()
        private val sockets = mutableSetOf<Socket>()
        @Volatile private var failed = false

        /** The local path of each address, least recently named first: a live playlist names new ones for as long as it is watched. */
        private val paths = object : LinkedHashMap<HttpUrl, String>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<HttpUrl, String>): Boolean =
                (size > MOST_ADDRESSES).also { if (it) addresses.remove(eldest.value) }
        }
        private val addresses = HashMap<String, HttpUrl>()
        private var named = 0

        /** The same one for an address each time: libVLC tells by it the segments it has. The extension helps it tell what it reads. */
        fun local(address: HttpUrl?): String = origin + when (address) {
            null -> "${prefix}none"
            else -> synchronized(paths) {
                paths.getOrPut(address) {
                    val extension = address.pathSegments.last().substringAfterLast('.', "").takeIf(EXTENSION::matches)
                    "$prefix${named++}${extension?.let { ".$it" }.orEmpty()}".also { addresses[it] = address }
                }
            }
        }

        fun addressAt(path: String): HttpUrl? = synchronized(paths) { addresses[path] }

        private val isLeft get() = left.count == 0L

        fun leave() {
            left.countDown()
            // A read waiting on them fails at once.
            synchronized(calls) { calls.toList() }.forEach(Call::cancel)
            synchronized(sockets) { sockets.toList() }.forEach(Socket::close)
        }

        fun answer(address: HttpUrl, range: String?, socket: Socket) {
            synchronized(sockets) { sockets += socket }
            try {
                // Whatever libVLC still asks of a stream that failed, its server is asked no more.
                if (isLeft || failed) return
                Answer(address, range, socket.getOutputStream()).give()
            } finally {
                synchronized(sockets) { sockets -= socket }
            }
        }

        private fun fail(failure: PlaybackState.Failed) {
            synchronized(left) {
                if (failed || isLeft) return
                failed = true
            }
            onFailure(failure)
        }

        /** What one connection of libVLC asked. */
        private inner class Answer(private val address: HttpUrl, private val range: String?, private val out: OutputStream) {
            private var begun = false

            fun give() {
                val failure = tryToGive() ?: return
                fail(failure)
                if (!begun) out.write(head("502 Bad Gateway"))
            }

            /** Null when it was given whole, or is wanted no more. */
            private fun tryToGive(): PlaybackState.Failed? {
                var tries = 0
                while (true) {
                    try {
                        gate.enter(ticket)
                        try {
                            // Another part of it did, while this one waited.
                            if (failed) return null
                            fetch()
                        } finally {
                            gate.leave(ticket)
                        }
                        return null
                    } catch (_: StreamGate.ReplacedException) {
                        return if (isLeft) null else PlaybackState.Failed(PlaybackError.NETWORK)
                    } catch (_: PlayerGoneException) {
                        return null
                    } catch (e: StatusException) {
                        return PlaybackState.Failed(if (ConnectionLimit.isReached(e.status)) PlaybackError.LIMIT_REACHED else PlaybackError.NETWORK, e.status)
                    } catch (_: UnreadableException) {
                        return PlaybackState.Failed(PlaybackError.FORMAT)
                    } catch (_: IOException) {
                        if (isLeft) return null
                        if (begun || tries == MOST_RETRIES) return PlaybackState.Failed(PlaybackError.NETWORK)
                        tries++
                        if (left.await((retryStep * tries).inWholeMilliseconds, TimeUnit.MILLISECONDS)) return null
                    }
                }
            }

            private fun fetch() {
                runBlocking { gate.pacer.spaced(address.host, address.port) }
                val request = Request.Builder().url(address).headers(headers).apply {
                    if (headers[USER_AGENT] == null) header(USER_AGENT, defaultUserAgent)
                    if (range != null) header("Range", range)
                }.build()
                val call = client.newCall(request)
                synchronized(calls) { calls += call }
                try {
                    // Left just before: nobody cancels it any more.
                    if (isLeft) throw StreamGate.ReplacedException()
                    call.execute().use(::pass)
                } finally {
                    synchronized(calls) { calls -= call }
                }
            }

            private fun pass(response: Response) {
                if (!response.isSuccessful) {
                    runBlocking { gate.pacer.failed(address.host, address.port, response.code) }
                    throw StatusException(response.code)
                }
                val body = response.body.source()
                val start = body.afterBlanks()
                if (body.rangeEquals(start, PLAYLIST_HEAD)) {
                    received.addAndGet(start)
                    body.skip(start)
                    return passPlaylist(body, response.request.url)
                }
                // A manifest of DASH or Smooth Streaming, or a page: libVLC would open by itself what the first two name.
                if (body.rangeEquals(start, XML_HEAD)) throw UnreadableException()
                val lines = listOfNotNull(
                    // Of a list that is none, libVLC would believe the type.
                    response.headers["Content-Type"]?.takeUnless(LIST_TYPE::containsMatchIn)?.let { "Content-Type: $it" },
                    response.headers["Content-Range"]?.takeIf { response.code == PARTIAL }?.let { "Content-Range: $it" },
                )
                give(head(if (response.code == PARTIAL) "206 Partial Content" else "200 OK", lines))
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = body.read(buffer)
                    if (read < 0) return
                    received.addAndGet(read.toLong())
                    give(buffer, read)
                }
            }

            private fun passPlaylist(body: BufferedSource, base: HttpUrl) {
                if (body.request(LONGEST_PLAYLIST)) throw UnreadableException()
                received.addAndGet(body.buffer.size)
                val playlist = withLocalAddresses(body.readUtf8(), base, ::local).toByteArray()
                give(head("200 OK", listOf("Content-Type: application/vnd.apple.mpegurl", "Content-Length: ${playlist.size}")))
                give(playlist)
            }

            private fun give(bytes: ByteArray, size: Int = bytes.size) {
                begun = true
                try {
                    out.write(bytes, 0, size)
                } catch (_: IOException) {
                    throw PlayerGoneException()
                }
            }
        }
    }

    /** What the relay needs of a request: libVLC asks nothing but GET. */
    private class LocalRequest(val path: String, val range: String?) {
        companion object {
            fun read(input: InputStream): LocalRequest? {
                val text = StringBuilder()
                while (!text.endsWith("\r\n\r\n")) {
                    val byte = input.read()
                    if (byte < 0 || text.length == LONGEST_REQUEST) return null
                    text.append(byte.toChar())
                }
                val lines = text.lines()
                val (method, path) = lines.first().split(' ').takeIf { it.size == 3 } ?: return null
                if (method != "GET") return null
                val range = lines.firstOrNull { it.startsWith("Range:", ignoreCase = true) }?.substringAfter(':')?.trim()
                // From its beginning is the whole: some panels refuse a part of a live stream.
                return LocalRequest(path, range?.takeIf { it != "bytes=0-" })
            }
        }
    }

    private class StatusException(val status: Int) : IOException("status $status")

    /** libVLC closed its side: it reads another segment, or stops. */
    private class PlayerGoneException : IOException("player gone")

    /** Neither a stream nor an HLS playlist. */
    private class UnreadableException : IOException("not a stream")

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val BACKLOG = 50
        const val TOKEN_BYTES = 16
        const val REQUEST_TIMEOUT_MS = 10_000
        const val LONGEST_REQUEST = 16 * 1024
        const val BUFFER_SIZE = 32 * 1024
        const val PARTIAL = 206
        const val MOST_RETRIES = 2

        /** More than the longest film cut in segments of two seconds. */
        const val MOST_ADDRESSES = 10_000
        const val LONGEST_PLAYLIST = 8L * 1024 * 1024
        val EXTENSION = Regex("[A-Za-z0-9]{1,5}")
        val PLAYLIST_HEAD = "#EXTM3U".encodeUtf8()
        val XML_HEAD = "<".encodeUtf8()
        val BYTE_ORDER_MARK = "\uFEFF".encodeUtf8()
        val LIST_TYPE = Regex("mpegurl|xml", RegexOption.IGNORE_CASE)

        fun head(status: String, lines: List<String> = emptyList()): ByteArray =
            (listOf("HTTP/1.1 $status") + lines + "Connection: close").joinToString("\r\n", postfix = "\r\n\r\n").toByteArray()

        /** Where a text begins, past its byte order mark and its blanks. */
        fun BufferedSource.afterBlanks(): Long {
            var index = if (rangeEquals(0, BYTE_ORDER_MARK)) BYTE_ORDER_MARK.size.toLong() else 0L
            while (index < LONGEST_BLANK && request(index + 1) && buffer[index].toInt().toChar() in " \t\r\n") index++
            return index
        }

        const val LONGEST_BLANK = 1024L
    }
}

/**
 * [playlist], read at [base], with every address it names replaced by [local], given null for one that is not over HTTP. A `data:` address
 * is left: it holds what it names.
 */
internal fun withLocalAddresses(playlist: String, base: HttpUrl, local: (HttpUrl?) -> String): String {
    fun replaced(address: String) = if (address.startsWith("data:", ignoreCase = true)) address else local(base.resolve(address))
    return playlist.split('\n').joinToString("\n") { raw ->
        val line = raw.trim()
        when {
            line.isEmpty() -> line
            line.startsWith("#") -> URI_ATTRIBUTE.replace(line) { "${it.groupValues[1]}\"${replaced(it.groupValues[2])}\"" }
            else -> replaced(line)
        }
    }
}

/** After a comma or the colon of the tag: a quoted value may hold the same letters. */
private val URI_ATTRIBUTE = Regex("""([:,]\s*URI=)"([^"]*)"""")
