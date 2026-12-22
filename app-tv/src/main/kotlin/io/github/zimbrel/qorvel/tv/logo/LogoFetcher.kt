package io.github.zimbrel.qorvel.tv.logo

import android.graphics.BitmapFactory
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import io.github.zimbrel.qorvel.core.net.NetClient
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import okio.Buffer
import java.io.IOException
import kotlin.time.Duration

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
) : Fetcher {

    /** Shared by the logos of one loader: at most [atOnce] downloads, each given up after [limit]. */
    class Downloads(atOnce: Int, private val limit: Duration) {
        private val places = Semaphore(atOnce)
        private val turns = Array(TURNS) { Mutex() }

        /** One logo is downloaded once, whatever the number of rows that wait for it. */
        suspend fun <T> turnOf(logo: Logo, block: suspend () -> T): T = turns[logo.hashCode().mod(TURNS)].withLock { block() }

        suspend fun <T : Any> run(block: suspend () -> T): T = places.withPermit {
            // A timeout is a cancellation: left as it is, Coil would let the row wait for ever.
            withTimeoutOrNull(limit) { block() } ?: throw IOException("logo given up")
        }
    }

    override suspend fun fetch(): FetchResult = stored() ?: downloads.turnOf(logo) { stored() ?: download() }

    private suspend fun download(): FetchResult {
        val bytes = downloads.run {
            net.get(logo.address, allowCrossHostRedirects = true, optional = true) { it.readRemaining(MAX_BYTES + 1L).readByteArray() }
        }
        if (bytes.size > MAX_BYTES) throw IOException("logo too large")
        if (!isImage(bytes)) throw IOException("not an image")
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

    class Factory(private val net: NetClient, private val downloads: Downloads) : Fetcher.Factory<Logo> {
        override fun create(data: Logo, options: Options, imageLoader: ImageLoader): Fetcher =
            LogoFetcher(data, options, imageLoader.diskCache, net, downloads)
    }

    companion object {
        /** Held in memory while it is checked; a logo rarely takes a tenth of it. */
        const val MAX_BYTES = 2 * 1024 * 1024

        /** More than the rows of a screen: two logos seldom wait for the same turn. */
        private const val TURNS = 64
    }
}
