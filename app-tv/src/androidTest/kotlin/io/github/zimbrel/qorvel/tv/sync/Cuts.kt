package io.github.zimbrel.qorvel.tv.sync

import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.RequestBody
import okhttp3.Response
import okio.Buffer
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/** Cuts the network under what a device sends to the journal, the connection being closed each time: as many times as [next] says, then never. */
internal class Cuts : Interceptor {
    enum class Cut {
        /** Half of the entries left. */
        HALF_WAY,

        /** The storage has them all, and its answer never comes. */
        BEFORE_THE_ANSWER,
    }

    private val planned = ConcurrentLinkedQueue<Cut>()
    private val made = AtomicInteger()

    /** How many were made. */
    val count: Int get() = made.get()

    fun next(vararg cuts: Cut) = planned.addAll(cuts)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val body = request.body
        val isSending = request.method == "POST" && request.url.encodedPath.endsWith("/entries")
        return when (if (isSending && body != null) planned.poll() else null) {
            null -> chain.proceed(request)
            Cut.HALF_WAY -> chain.proceed(request.newBuilder().method(request.method, HalfOf(checkNotNull(body))).build())
            Cut.BEFORE_THE_ANSWER -> {
                chain.proceed(request).close()
                throw cut()
            }
        }
    }

    private fun cut(): IOException {
        made.incrementAndGet()
        return IOException("cut by the test")
    }

    private inner class HalfOf(private val whole: RequestBody) : RequestBody() {
        override fun contentType(): MediaType? = whole.contentType()

        override fun contentLength(): Long = whole.contentLength()

        override fun writeTo(sink: BufferedSink) {
            val bytes = Buffer().also(whole::writeTo)
            sink.write(bytes, bytes.size / 2)
            sink.flush()
            throw cut()
        }
    }
}
