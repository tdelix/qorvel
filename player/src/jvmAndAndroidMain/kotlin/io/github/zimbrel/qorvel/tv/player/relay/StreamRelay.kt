package io.github.zimbrel.qorvel.tv.player.relay

import io.github.zimbrel.qorvel.core.sources.ConnectionLimit
import io.github.zimbrel.qorvel.tv.player.Parts
import io.github.zimbrel.qorvel.tv.player.Parts.Companion.offersParts
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.media3.USER_AGENT
import io.github.zimbrel.qorvel.tv.player.media3.forChannel
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketException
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
import java.io.Closeable
import java.io.IOException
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
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Gives a player with a network of its own, as libVLC, the streams from an address of this device, and asks the real ones itself, over the
 * app's OkHttp. Left to itself, such a player would open the next stream beside the one before, send the headers of a channel wherever a
 * redirect or a playlist leads, tell of a failure neither its status nor its cause, and write addresses in the log.
 *
 * What it guarantees, for all that is read through the address [serve] gives:
 * - One stream at a time: each connection waits for its turn at the gate, which lets those of a play open once the ones of the plays before
 *   are closed. Those of one play, a playlist and its segments, go together. An item to move in is read in parts, one at a time: a player
 *   opens the next one before it closes the one before, which is closed here first. No connection is kept once done with.
 * - The headers of the item go to its own server alone, wherever a redirect or a playlist leads, but the `User-Agent`, the default one for
 *   want of another, and the `Referer`, which go with every request. Those the player sends are left out, but the part it asks for.
 * - [leave], [serve] and [close] cancel the connections of the stream under way to its server. They do not wait for the last one to end:
 *   the gate does, before it lets the next play open. Those to the player stay open for it to stop first after a [leave], and are closed
 *   at once by the two others. A broadcast goes on there with packets that mean nothing: libVLC obeys nothing while it waits for bytes.
 *
 * The playlists are rewritten for all they name to come this way too, their tags being read as libVLC does. The address changes with each
 * stream and cannot be guessed: any app of the device may ask this one. It listens from the first stream to [close], on this device alone.
 * The player is to reach it without a proxy.
 *
 * [serve], [leave] and [close] are called on one thread; nothing is served after [close].
 *
 * @param isForMpv refuses, beside what is refused to libVLC, what mpv alone would open by itself: the other lists it follows. What is given to
 * libVLC is what it always was.
 * @param retryStep a connection the network cut before its answer is tried again after it, then after twice that; a status never is.
 * @param requestTimeout the longest a connection takes to say what it asks.
 * @param writingTimeout the longest the bytes on their way to the player as its stream is left may take: past it, they wait for a player that
 * reads no more.
 */
class StreamRelay internal constructor(
    okHttp: OkHttpClient,
    private val defaultUserAgent: String,
    private val gate: StreamGate,
    private val isForMpv: Boolean = false,
    private val retryStep: Duration = RETRY_STEP,
    private val requestTimeout: Duration = 10.seconds,
    private val writingTimeout: Duration = 50.milliseconds,
    private val newServer: () -> ServerSocket = { ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK)) },
) : AutoCloseable {
    /**
     * @param okHttp the client of the app, whose rules hold for the streams too; it is neither changed nor closed.
     * @param defaultUserAgent sent for an item that has no `User-Agent` of its own.
     * @param gate shared by every engine of the app, for no stream of one to open beside one of another.
     * @param isForMpv whether the player is mpv, which opens by itself what other lists than those of HLS name: they are refused.
     */
    constructor(okHttp: OkHttpClient, defaultUserAgent: String, gate: StreamGate, isForMpv: Boolean) : this(okHttp, defaultUserAgent, gate, isForMpv, RETRY_STEP)

    // Keeps no connection once done with it: a panel may count an idle one as a second stream.
    private val streams = okHttp.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).addNetworkInterceptor(gate.redirects).build()
    private val random = SecureRandom()
    private var server: ServerSocket? = null
    private var threads: ExecutorService? = null

    /** The connections that have not said yet what they ask, the oldest first: any app may open some, libVLC asks at once. */
    private val silent = LinkedHashSet<Socket>()

    @Volatile private var play: Play? = null

    /**
     * The local address of [item], which replaces the one before; null when it is not over HTTP or has headers HTTP refuses. Its bytes are
     * added to [received]; [onFailure] is called once, on any thread, when it can no longer be read.
     *
     * @param ticket the turn of this play, just taken at the gate with [StreamGate.ticket]: nothing opens once a newer one was taken.
     */
    fun serve(item: PlaybackItem, ticket: Long, received: AtomicLong, onFailure: (PlaybackState.Failed) -> Unit): String? {
        leave().close()
        val url = item.url.toHttpUrlOrNull() ?: return null
        val headers = try {
            item.headers.toHeaders()
        } catch (_: IllegalArgumentException) {
            return null
        }
        val port = listen()
        val token = ByteArray(TOKEN_BYTES).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val next = Play("http://$LOOPBACK:$port", "/$token/", url, streams.forChannel(item), headers, ticket, received, item.isMovable, onFailure)
        play = next
        return next.local
    }

    /**
     * Whether the server of the stream under way gives it in parts, as its first answer said: null until it came, and for a stream that
     * is not to be moved in. Nothing is asked for it; libVLC takes some files for ones to move in whatever their server gives of them.
     */
    val givesParts: Boolean? get() = play?.givesParts

    /**
     * Closes the connections of the stream under way to its server. Those to the player wait for what this returns to be closed, once the
     * player has stopped, or for [PLAYER_STOPS_MS]: told that the stream ends, libVLC would play out the sound it has before it stops.
     */
    fun leave(): AutoCloseable {
        val left = play ?: return AutoCloseable {}
        play = null
        left.leave()
        return AutoCloseable(left::playerStopped)
    }

    override fun close() {
        leave().close()
        server?.closeQuietly()
        synchronized(silent) { silent.toList() }.forEach { it.closeQuietly() }
        threads?.shutdown()
    }

    /** The port listened to. */
    private fun listen(): Int {
        server?.let { return it.localPort }
        val pool = Executors.newCachedThreadPool { Thread(it, "vlc-relay").apply { isDaemon = true } }
        val listening = newServer()
        server = listening
        threads = pool
        pool.execute {
            while (!listening.isClosed) {
                val socket = try {
                    listening.accept()
                } catch (_: IOException) {
                    // Closed, or the device is short of files for an instant.
                    if (!listening.isClosed) Thread.sleep(ACCEPT_AGAIN_MS)
                    continue
                }
                hold(socket)
                try {
                    pool.execute { answer(socket) }
                } catch (_: RejectedExecutionException) {
                    // Closed since.
                    socket.closeQuietly()
                    release(socket)
                }
            }
        }
        return listening.localPort
    }

    /** Lets [socket] say what it asks, in the place of the oldest that does not when there are too many. */
    private fun hold(socket: Socket) {
        val oldest = synchronized(silent) {
            silent += socket
            if (silent.size > MOST_SILENT) silent.first().also(silent::remove) else null
        }
        oldest?.closeQuietly()
    }

    private fun release(socket: Socket) {
        synchronized(silent) { silent -= socket }
    }

    private fun answer(socket: Socket) = try {
        socket.use {
            val request = try {
                LocalRequest.read(socket, requestTimeout)
            } finally {
                release(socket)
            }
            if (request == null) return@use
            val asked = play
            // Asked as a proxy is, with the whole address: one of another server is none of its own, and is not found.
            val address = asked?.addressAt(request.path.removePrefix(asked.origin))
            if (asked != null && address != null) asked.answer(address, request.range, socket) else socket.output().write(head("404 Not Found"))
        }
    } catch (_: IOException) {
        // libVLC gone, or the stream left.
    }

    /** One stream, all it names included: a playlist, its segments, its keys. */
    private inner class Play(
        val origin: String,
        prefix: String,
        private val item: HttpUrl,
        private val client: OkHttpClient,
        private val headers: Headers,
        private val ticket: Long,
        private val received: AtomicLong,
        private val isMovable: Boolean,
        private val onFailure: (PlaybackState.Failed) -> Unit,
    ) {
        private val left = CountDownLatch(1)
        private val calls = mutableSetOf<Call>()

        /** The connections of the player, by what each was given. */
        private val sockets = mutableMapOf<Socket, Answer?>()
        private val playerStopped = CountDownLatch(1)
        @Volatile private var failed = false

        private val addresses = LocalAddresses(prefix, item)

        /** The part of the item being read, for one to move in. */
        private var part: Answer? = null

        /** What the answer of the server to the item said of its parts. */
        @Volatile var givesParts: Boolean? = null
            private set

        /** Where libVLC asks for the stream. */
        val local: String get() = origin + addresses.itemPath

        fun addressAt(path: String): HttpUrl? = addresses.addressAt(path)

        private val isLeft get() = left.count == 0L

        fun leave() {
            left.countDown()
            // A read waiting on them fails at once.
            synchronized(calls) { calls.toList() }.forEach(Call::cancel)
            // The stream itself alone stays open: libVLC reads a list and its segments from threads that its stop waits for and does not
            // interrupt.
            val (kept, closed) = synchronized(sockets) { sockets.toList() }.partition { (_, answer) -> answer != null && answer.isStream }
            closed.forEach { (socket, _) -> socket.closeQuietly() }
            if (kept.isEmpty()) return
            threads?.execute {
                // Nor does one that waits for the player to read it, which would keep its turn: the player has enough of it for now.
                if (!playerStopped.await(writingTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)) {
                    kept.forEach { (socket, answer) -> if (answer?.isWriting == true) socket.closeQuietly() }
                }
                playerStopped.await(PLAYER_STOPS_MS, TimeUnit.MILLISECONDS)
                playerStopped()
            }
        }

        /** Closes what is still open to the player. */
        fun playerStopped() {
            playerStopped.countDown()
            synchronized(sockets) { sockets.keys.toList() }.forEach { it.closeQuietly() }
        }

        fun answer(address: HttpUrl, range: String?, socket: Socket) {
            synchronized(sockets) { sockets[socket] = null }
            try {
                // Whatever libVLC still asks of a stream that failed, its server is asked no more.
                if (isLeft || failed) return
                val answer = Answer(address, range, socket)
                synchronized(sockets) { sockets[socket] = answer }
                if (isMovable && address == item) synchronized(addresses) { part.also { part = answer } }?.replace()
                answer.give()
                if (isLeft && answer.isStream) answer.goOnUntil(playerStopped)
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
        private inner class Answer(private val address: HttpUrl, range: String?, private val socket: Socket) {
            private val out = socket.output()
            private var begun = false

            /** Whether what the player has may be made of the packets of a broadcast, and how many bytes it is. */
            private var isBroadcast = true
            private var given = 0L

            /** Bytes are on their way to the player, which may be long to take them. */
            @Volatile var isWriting = false
                private set
            private val done = CountDownLatch(1)
            @Volatile private var isReplaced = false
            @Volatile private var reading: Call? = null

            /** Whether the bytes of the item itself are given: those of a stream, not of a list. */
            @Volatile var isStream = false
                private set

            /** Whether the item is asked for, to be moved in. */
            private val isOfParts = isMovable && address == item

            /** From its beginning is the whole: some panels refuse a part of a live stream. */
            private val range = range?.takeIf { isOfParts || it != Parts.WHOLE }

            fun give() {
                try {
                    val failure = tryToGive() ?: return
                    fail(failure)
                    if (!begun) out.write(head("502 Bad Gateway"))
                } finally {
                    done.countDown()
                }
            }

            /** The stream is left: the player is given nothing more of it, nor told that it ends, until it has [stopped]. */
            fun goOnUntil(stopped: CountDownLatch) {
                if (isBroadcast && given > PACKET_SIZE) {
                    // The packet under way first, for the next ones to begin where they are awaited.
                    val rest = (PACKET_SIZE - given % PACKET_SIZE).toInt() % PACKET_SIZE
                    out.write(ByteArray(rest) { STUFFING })
                    repeat(MOST_EMPTY_BURSTS) {
                        out.write(EMPTY_PACKETS)
                        if (stopped.await(EMPTY_EVERY_MS, TimeUnit.MILLISECONDS)) return
                    }
                }
                stopped.await(PLAYER_STOPS_MS, TimeUnit.MILLISECONDS)
            }

            /** Another part is wanted instead: returns once the connection of this one is closed. */
            fun replace() {
                isReplaced = true
                reading?.cancel()
                socket.closeQuietly()
                done.await()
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
                        if (isLeft || isReplaced) return null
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
                    reading = call
                    // Left just before: nobody cancels it any more.
                    if (isReplaced) throw PlayerGoneException()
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
                // A manifest of DASH or Smooth Streaming, or a page: libVLC would open by itself what the first two name. The stream alone may
                // be one, from its beginning: a part of it, a segment or a key may begin with any byte.
                if (address == item && (response.code != PARTIAL || range == Parts.WHOLE)) {
                    if (body.rangeEquals(start, XML_HEAD) || isForMpv && body.isFollowedByMpv()) throw UnreadableException()
                }
                val isWhole = isOfParts && response.code != PARTIAL
                if (isOfParts) givesParts = !isWhole || response.offersParts
                // Told to give parts, it gives the whole: libVLC would go on with what is closed.
                if (isWhole && range != null && range != Parts.WHOLE) throw UnreadableException()
                val lines = listOfNotNull(
                    // Of a list that is none, libVLC would believe the type.
                    response.headers["Content-Type"]?.takeUnless(LIST_TYPE::containsMatchIn)?.let { "Content-Type: $it" },
                    response.headers["Content-Range"]?.takeIf { response.code == PARTIAL }?.let { "Content-Range: $it" },
                    "Accept-Ranges: bytes".takeIf { isWhole && response.offersParts },
                    response.headers["Content-Length"]?.takeIf { isWhole }?.let { "Content-Length: $it" },
                )
                give(head(if (response.code == PARTIAL) "206 Partial Content" else "200 OK", lines))
                isStream = address == item
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = body.read(buffer)
                    if (read < 0) return
                    received.addAndGet(read.toLong())
                    give(buffer, read)
                    note(buffer, read)
                }
            }

            /** Looks at where the first two packets of a broadcast begin, in what was just given: nothing waits for the second one. */
            private fun note(bytes: ByteArray, size: Int) {
                for (start in longArrayOf(0, PACKET_SIZE.toLong())) {
                    if (start in given until given + size && bytes[(start - given).toInt()] != PACKET_START) isBroadcast = false
                }
                given += size
            }

            private fun passPlaylist(body: BufferedSource, base: HttpUrl) {
                if (body.request(LONGEST_PLAYLIST)) throw UnreadableException()
                received.addAndGet(body.buffer.size)
                val playlist = addresses.localPlaylist(body.readUtf8(), address, base, origin).toByteArray()
                give(head("200 OK", listOf("Content-Type: application/vnd.apple.mpegurl", "Content-Length: ${playlist.size}")))
                give(playlist)
            }

            private fun give(bytes: ByteArray, size: Int = bytes.size) {
                begun = true
                isWriting = true
                try {
                    // Left just before: nobody would close it any more.
                    if (isLeft) throw PlayerGoneException()
                    out.write(bytes, 0, size)
                } catch (_: IOException) {
                    throw PlayerGoneException()
                } finally {
                    isWriting = false
                }
            }
        }
    }

    /** What the relay needs of a request: libVLC asks nothing but GET. */
    private class LocalRequest(val path: String, val range: String?) {
        companion object {
            /** Null when it is none, or takes more than [timeout] in all. */
            fun read(socket: Socket, timeout: Duration): LocalRequest? {
                val input = socket.input()
                val deadline = System.nanoTime() + timeout.inWholeNanoseconds
                val text = StringBuilder()
                while (!text.endsWith("\r\n\r\n")) {
                    val leftMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                    if (leftMs <= 0) return null
                    socket.soTimeout = leftMs.toInt()
                    val byte = input.read()
                    if (byte < 0 || text.length == LONGEST_REQUEST) return null
                    text.append(byte.toChar())
                }
                val lines = text.lines()
                val (method, path) = lines.first().split(' ').takeIf { it.size == 3 } ?: return null
                if (method != "GET") return null
                val range = lines.firstOrNull { it.startsWith("Range:", ignoreCase = true) }?.substringAfter(':')?.trim()
                return LocalRequest(path, range)
            }
        }
    }

    private class StatusException(val status: Int) : IOException("status $status")

    /** libVLC closed its side: it reads another segment, or stops. */
    private class PlayerGoneException : IOException("player gone")

    private companion object {
        val RETRY_STEP = 1.seconds
        const val LOOPBACK = "127.0.0.1"
        const val BACKLOG = 50
        const val MOST_SILENT = 32
        const val ACCEPT_AGAIN_MS = 100L
        const val TOKEN_BYTES = 16
        const val LONGEST_REQUEST = 16 * 1024
        const val BUFFER_SIZE = 32 * 1024
        const val PARTIAL = 206
        const val MOST_RETRIES = 2

        /** Longer than libVLC takes to stop, the sound it has included. To stay under the 5 s after which an engine that does not stop is stuck. */
        const val PLAYER_STOPS_MS = 4_000L

        /** Of an MPEG transport stream. */
        const val PACKET_SIZE = 188
        const val PACKET_START: Byte = 0x47
        const val STUFFING: Byte = -1

        /** Null packets, as many as libVLC reads in one go before it looks at what it is asked. */
        val EMPTY_PACKETS = ByteArray(100 * PACKET_SIZE) { index ->
            when (index % PACKET_SIZE) {
                0 -> PACKET_START
                1 -> 0x1F
                3 -> 0x10
                else -> STUFFING
            }
        }
        const val EMPTY_EVERY_MS = 20L
        const val MOST_EMPTY_BURSTS = 10

        const val LONGEST_PLAYLIST = 8L * 1024 * 1024
        val PLAYLIST_HEAD = "#EXTM3U".encodeUtf8()
        val XML_HEAD = "<".encodeUtf8()
        val BYTE_ORDER_MARK = "\uFEFF".encodeUtf8()
        val LIST_TYPE = Regex("mpegurl|xml", RegexOption.IGNORE_CASE)

        fun Socket.input(): InputStream = opening { getInputStream() }

        fun Socket.output(): OutputStream = opening { getOutputStream() }

        /**
         * Another thread may close the connection meanwhile. Android 7 then loses the [IOException] of the system on its way, and throws a [NullPointerException] in its place, before the connection
         * is even said to be closed.
         */
        private inline fun <T> opening(open: () -> T): T = try {
            open()
        } catch (e: NullPointerException) {
            throw SocketException("closed as it was opened").apply { initCause(e) }
        }

        /** The system may fail to close one: the others are closed all the same, and whoever closes it goes on. */
        fun Closeable.closeQuietly() = try {
            close()
        } catch (_: IOException) {
            // There is nothing more to do of it.
        }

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
