package io.github.zimbrel.qorvel.tv.player.media3

import android.net.Uri
import android.os.Trace
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.runBlocking
import java.io.InterruptedIOException

/**
 * [upstream], opened in the turn [gate] gives play [ticket]: never beside a connection of another play, and spaced from the
 * requests to its server. A status of failure it answers holds back the requests that can do without that server, but for a part its file does
 * not have: that is no refusal.
 */
@OptIn(UnstableApi::class)
internal class GatedDataSource(private val upstream: DataSource, private val gate: StreamGate, private val ticket: Long) : DataSource {
    private var entered = false

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        traced("Stream.turn") { gate.enter(ticket) }
        entered = true
        // Media3 closes a source whose opening failed: the turn is given back there.
        val uri = dataSpec.uri
        val host = uri.host ?: return upstream.open(dataSpec)
        val port = uri.port.takeIf { it >= 0 } ?: if (uri.scheme.equals("https", ignoreCase = true)) HTTPS_PORT else HTTP_PORT
        traced("Stream.spacing") { paced { gate.pacer.spaced(host, port) } }
        return try {
            traced("Stream.open") { upstream.open(dataSpec) }
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            try {
                if (e.responseCode != NO_SUCH_PART) paced { gate.pacer.failed(host, port, e.responseCode) }
            } catch (_: InterruptedIOException) {
                // The status is what the caller is told; the interruption stays for the loader to see.
                Thread.currentThread().interrupt()
            }
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = upstream.read(buffer, offset, length)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        try {
            upstream.close()
        } finally {
            if (entered) {
                entered = false
                gate.leave(ticket)
            }
        }
    }

    // On the loader's thread, which Media3 interrupts to cancel a load.
    private fun paced(block: suspend () -> Unit) = try {
        runBlocking { block() }
    } catch (e: InterruptedException) {
        throw InterruptedIOException(e.message)
    }

    /** In the system trace, which tells what a zap waits for. */
    private inline fun <T> traced(name: String, block: () -> T): T {
        Trace.beginSection(name)
        try {
            return block()
        } finally {
            Trace.endSection()
        }
    }

    private companion object {
        const val HTTP_PORT = 80
        const val HTTPS_PORT = 443
        const val NO_SUCH_PART = 416
    }
}
