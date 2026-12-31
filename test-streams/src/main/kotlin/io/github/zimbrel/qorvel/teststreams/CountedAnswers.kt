package io.github.zimbrel.qorvel.teststreams

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.Buffer
import okio.BufferedSink
import java.io.InterruptedIOException

/**
 * Serves [TestStreams], each segment spread over [segmentMs], and tells what was given at the same time, by path: a [WatchedConnections]
 * in front of it counts the connections but does not know what they carry. What is asked beside an answer under way is dealt with as
 * [beside] says.
 */
class CountedAnswers(private val segmentMs: Long, private val beside: Beside = Beside.SERVED) : Dispatcher() {
    /** What a provider does of a second connection. */
    enum class Beside {
        SERVED,

        /** Answered 403. */
        REFUSED,

        /** Closed without an answer. */
        CUT,
    }

    private val whole = TestStreams.dispatcher()
    private val lock = Any()
    private val underWay = mutableListOf<String>()
    private val askedPaths = mutableListOf<String>()
    private val refusedPaths = mutableListOf<String>()
    private val together = mutableSetOf<List<String>>()

    /** Every path asked for, those not served included, in the order they came. */
    val asked: List<String> get() = synchronized(lock) { askedPaths.toList() }

    /** The paths asked for beside another, and not served. */
    val refused: List<String> get() = synchronized(lock) { refusedPaths.toList() }

    /** What was under way each time an answer began beside others, itself last. */
    val atOnce: Set<List<String>> get() = synchronized(lock) { together.toSet() }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        synchronized(lock) {
            askedPaths += path
            if (underWay.isNotEmpty() && beside != Beside.SERVED) {
                refusedPaths += path
                return if (beside == Beside.REFUSED) MockResponse(code = 403) else MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
            }
            underWay += path
            if (underWay.size > 1) together += underWay.toList()
        }
        val response = whole.dispatch(request)
        val bytes = Buffer().also { response.body?.writeTo(it) }.readByteArray()
        return response.newBuilder().body(Spread(path, bytes, if (path.endsWith(".ts")) segmentMs else 0)).build()
    }

    private inner class Spread(private val path: String, private val bytes: ByteArray, private val lasting: Long) : MockResponseBody {
        private var over = false
        override val contentLength = bytes.size.toLong()

        override fun writeTo(sink: BufferedSink) {
            try {
                for (part in 0 until PARTS) {
                    // Over before its last bytes: once it has them, the client may ask for the next one.
                    if (part == PARTS - 1) isOver()
                    val from = bytes.size * part / PARTS
                    sink.write(bytes, from, bytes.size * (part + 1) / PARTS - from)
                    sink.flush()
                    if (part < PARTS - 1) Thread.sleep(lasting / PARTS)
                }
            } catch (e: InterruptedException) {
                throw InterruptedIOException(e.message)
            } finally {
                isOver()
            }
        }

        private fun isOver() {
            if (!over) synchronized(lock) { underWay -= path }
            over = true
        }
    }

    private companion object {
        const val PARTS = 20
    }
}
