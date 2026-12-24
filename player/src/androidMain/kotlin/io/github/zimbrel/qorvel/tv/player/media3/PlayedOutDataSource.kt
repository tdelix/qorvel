package io.github.zimbrel.qorvel.tv.player.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/** How the stream of an item broke off, for its engine to say once what came of it was played. */
internal class BreakOff(private val isRecording: Boolean) {
    /** Whether the item is one stream read from end to end; not so a playlist, whose files are asked for again one by one. */
    @Volatile
    var isOneStream = false

    /** Null as long as it did not. */
    @Volatile
    var cause: IOException? = null

    /** Whether nothing is to be asked after it: a recording whose length is known goes on from the bytes that are missing. */
    fun isTheEnd(hasLength: Boolean): Boolean = isOneStream && !(isRecording && hasLength)
}

/**
 * [upstream], ended where it breaks off once something of it came, [breakOff] being told. Told of the failure itself, Media3 either asks
 * for the stream again as it runs out, at once and as often as it breaks off, or, asked not to, fails before it plays what it holds
 * when no decoder is ready yet.
 */
@OptIn(UnstableApi::class)
internal class PlayedOutDataSource(private val upstream: DataSource, private val breakOff: BreakOff) : DataSource {
    private var hasLength = false
    private var hasReceived = false

    override fun open(dataSpec: DataSpec): Long {
        hasReceived = false
        return upstream.open(dataSpec).also { hasLength = it != C.LENGTH_UNSET.toLong() }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = try {
        upstream.read(buffer, offset, length).also { if (it > 0) hasReceived = true }
    } catch (e: IOException) {
        if (!hasReceived || !breakOff.isTheEnd(hasLength)) throw e
        breakOff.cause = e
        C.RESULT_END_OF_INPUT
    }

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() = upstream.close()
}
