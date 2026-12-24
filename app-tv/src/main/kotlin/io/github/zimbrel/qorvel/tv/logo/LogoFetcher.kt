package io.github.zimbrel.qorvel.tv.logo

import android.graphics.BitmapFactory
import coil3.Extras
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.RequestKind
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.io.readByteArray
import okio.Buffer
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration

/** Decides when a download runs. */
internal fun interface DownloadGate {
    /** Returns once [download] went to its end; stopped halfway, it may be run again. What it throws is thrown. */
    suspend fun run(download: suspend () -> Unit)

    companion object {
        val Open = DownloadGate { it() }
    }
}

/**
 * Gives Coil the file of a [Logo]: from the disk, else through [net], whose rules hold for the logos too (redirects,
 * timeouts, User-Agent, failures without the address). Only an image is stored, without the headers it came with: a
 * failure, or a page in place of the image, would hide the logo for good.
 */
internal class LogoFetcher(
    private val logo: Logo,
    private val options: Options,
    private val disk: DiskCache?,
    private val net: NetClient,
    private val downloads: Downloads,
    private val failures: LogoFailures,
) : Fetcher {

    /**
     * Shared by the logos of one loader: at most [atOnce] downloads, each request given up [limit] after it began, and each run
     * by [gate].
     */
    class Downloads(atOnce: Int, val limit: Duration, private val gate: DownloadGate = DownloadGate.Open) {
        private val places = Semaphore(atOnce)
        private val turns = HashMap<Logo, Turn>()
        private val servers = ConcurrentHashMap<String, Mutex>()

        /** That of one logo, kept for as long as [rows] of them are at it or wait for it. */
        private class Turn(var rows: Int = 0) {
            val lock = Mutex()
        }

        /** One logo is downloaded once, whatever the number of rows that wait for it; it holds back no other, which may be of a server that is free. */
        suspend fun <T> turnOf(logo: Logo, block: suspend () -> T): T {
            val turn = synchronized(turns) { turns.getOrPut(logo) { Turn() }.also { it.rows++ } }
            try {
                return turn.lock.withLock { block() }
            } finally {
                synchronized(turns) { if (--turn.rows == 0) turns.remove(logo) }
            }
        }

        /**
         * Runs [block], the download of [logo], once it has a place. A server gives one picture at a time: the next one from it waits before
         * it takes a place, that a slow server does not hold them all while another is free.
         */
        suspend fun run(logo: Logo, block: suspend () -> ByteArray): ByteArray {
            val server = servers.getOrPut(logo.server) { Mutex() }
            var read: ByteArray? = null
            gate.run { server.withLock { places.withPermit { read = block() } } }
            return checkNotNull(read) { "the gate let nothing through" }
        }
    }

    override suspend fun fetch(): FetchResult = stored() ?: downloads.turnOf(logo) { stored() ?: download() }

    private suspend fun download(): FetchResult {
        if (failures.holdsBack(logo)) throw IOException("logo failed before")
        options.extras[BEFORE_ASKING]?.invoke()
        val bytes = try {
            downloads.run(logo) {
                net.get(logo.address, allowCrossHostRedirects = true, kind = RequestKind.PICTURE, limit = downloads.limit) {
                    it.readRemaining(MAX_BYTES + 1L).readByteArray()
                }
            }
        } catch (e: NetException) {
            // Stopped behind another app, it did not fail.
            if (e !is NetException.Behind) failures.add(logo, isFinal = e is NetException.HttpStatus && e.code in GONE)
            throw e
        }
        if (bytes.size > MAX_BYTES || !isImage(bytes)) {
            // Too large says the same each time; a page or nothing where the image should be may be a server that limits what it gives,
            // and gives it later: it rests as a refusal does, and is asked once more after.
            failures.add(logo, isFinal = bytes.size > MAX_BYTES)
            throw IOException("not a logo")
        }
        store(bytes)
        return SourceFetchResult(ImageSource(Buffer().write(bytes), options.fileSystem), mimeType = null, DataSource.NETWORK)
    }

    private fun stored(): FetchResult? = disk.orSkipped { openSnapshot(logo.key) }?.let {
        SourceFetchResult(ImageSource(it.data, options.fileSystem, logo.key, closeable = it), mimeType = null, DataSource.DISK)
    }

    private fun store(bytes: ByteArray) {
        disk.orSkipped {
            openEditor(logo.key)?.let { editor ->
                try {
                    fileSystem.write(editor.data) { write(bytes) }
                    editor.commit()
                } catch (e: IOException) {
                    editor.abort()
                    throw e
                }
            }
        }
    }

    /** The logos do without a disk that is full, or closed by a change of level. */
    private inline fun <T> DiskCache?.orSkipped(use: DiskCache.() -> T?): T? = try {
        this?.use()
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) {
        null
    }

    private fun isImage(bytes: ByteArray): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    class Factory(private val net: NetClient, private val downloads: Downloads, private val failures: LogoFailures) : Fetcher.Factory<Logo> {
        override fun create(data: Logo, options: Options, imageLoader: ImageLoader): Fetcher =
            LogoFetcher(data, options, imageLoader.diskCache, net, downloads, failures)
    }

    companion object {
        /** Held in memory while it is checked; a logo rarely takes a tenth of it. */
        const val MAX_BYTES = 2 * 1024 * 1024

        /** What a request waits for once it is known that the network has to be asked. */
        val BEFORE_ASKING = Extras.Key<(suspend () -> Unit)?>(default = null)

        /** The server knows it has no such file. */
        private val GONE = setOf(404, 410)
    }
}
