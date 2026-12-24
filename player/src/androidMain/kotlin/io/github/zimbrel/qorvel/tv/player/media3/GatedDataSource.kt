package io.github.zimbrel.qorvel.tv.player.media3

import android.net.Uri
import android.os.Trace
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import io.github.zimbrel.qorvel.core.net.HostPacer
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.media3.OpeningRequests.Way
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.InterruptedIOException

/**
 * [plain], opened in the turn [gate] gives play [ticket]: never beside a connection of another play, and spaced from the requests to its
 * server. Those [opening] lets go through one connection go through [kept] instead, and follow one another without a pause as long as that
 * connection is there. A status of failure the server answers holds back the requests that can do without it, but for a part its file does
 * not have: that is no refusal.
 */
@OptIn(UnstableApi::class)
internal class GatedDataSource(
    private val plain: DataSource,
    private val kept: DataSource,
    private val gate: StreamGate,
    private val ticket: Long,
    private val opening: OpeningRequests,
) : DataSource {
    private var upstream = plain
    private var entered = false

    override fun addTransferListener(transferListener: TransferListener) {
        plain.addTransferListener(transferListener)
        kept.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        traced("Stream.turn") { gate.enter(ticket) }
        try {
            failing { followOrStop(dataSpec.uri) }
        } catch (e: IOException) {
            gate.leave(ticket)
            throw e
        }
        entered = true
        // Media3 asks for its lists compressed, and for nothing else but a key.
        val way = opening.begins(isList = dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP), dataSpec.uri.server())
        upstream = if (way == Way.ALONE) plain else kept
        return failing { openInTurn(dataSpec, way) }.also { opening.answeredBy(upstream.uri?.server()) }
    }

    /**
     * Keeps a connection for the next request only where that one is to start at once: one that waits for it would be closed, were the item
     * left meanwhile, just before the first of the next item opens, and a panel slow to see it closed would refuse that one.
     */
    private fun followOrStop(uri: Uri) {
        val host = uri.host ?: return
        if (opening.isGoing && !paced { gate.pacer.letsFollow(host, uri.portOrDefault(), opening.token) }) opening.over()
    }

    private fun Uri.portOrDefault() = port.takeIf { it >= 0 } ?: if (scheme.equals("https", ignoreCase = true)) HTTPS_PORT else HTTP_PORT

    private fun Uri.server(): String? = host?.let { "${it.lowercase()}:${portOrDefault()}" }

    private fun openInTurn(dataSpec: DataSpec, way: Way): Long {
        // Media3 closes a source whose opening failed: the turn is given back there.
        val host = dataSpec.uri.host ?: return upstream.open(dataSpec)
        val port = dataSpec.uri.portOrDefault()
        fun await(follows: HostPacer.Opening? = null) = traced("Stream.spacing") { paced { gate.pacer.spaced(host, port, follows) } }
        if (way != Way.FOLLOWS) {
            await()
            return ask(dataSpec, host, port)
        }
        await(opening.token)
        return throughTheOneBefore { ask(dataSpec, host, port) } ?: run {
            await()
            ask(dataSpec, host, port)
        }
    }

    /** What [ask] gives through the connection of the request before; null, nothing being asked, when it is no longer there. */
    private fun throughTheOneBefore(ask: () -> Long): Long? {
        val reuse = OnlyReused()
        opening.reuse = reuse
        return try {
            ask()
        } catch (e: IOException) {
            if (!reuse.isGone) throw e
            upstream.close()
            null
        } finally {
            opening.reuse = null
        }
    }

    private fun ask(dataSpec: DataSpec, host: String, port: Int): Long = try {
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

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = failing { upstream.read(buffer, offset, length) }

    private inline fun <T> failing(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        opening.over()
        throw e
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        try {
            upstream.close()
        } finally {
            if (entered) {
                entered = false
                // Before the turn is given back, which lets another stream open.
                if (!opening.ends()) gate.leave(ticket)
            }
        }
    }

    // On the loader's thread, which Media3 interrupts to cancel a load.
    private fun <T> paced(block: suspend () -> T): T = try {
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
