package io.github.zimbrel.qorvel.tv.player.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import okhttp3.Call

/**
 * The source [over] builds from [calls], whose connection is closed at once when it is left before its end. Closing the body alone, OkHttp
 * reads on for up to 100 ms in the hope of keeping a connection its pool would not keep, and the next one waits for that.
 */
@OptIn(UnstableApi::class)
internal class CutOffDataSource(calls: Call.Factory, over: (Call.Factory) -> DataSource) : DataSource {
    @Volatile
    private var call: Call? = null
    private val upstream = over(Call.Factory { request -> calls.newCall(request).also { call = it } })

    override fun open(dataSpec: DataSpec): Long = upstream.open(dataSpec)

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = upstream.read(buffer, offset, length)

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    /** The socket is closed when this returns. Nothing is left to cancel of a body read to its end. */
    override fun close() {
        try {
            if (cuts) call?.cancel()
        } finally {
            call = null
            upstream.close()
        }
    }

    /** Bench only: false for what it was before. */
    companion object {
        @Volatile
        var cuts = true
    }
}
