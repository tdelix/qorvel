package io.github.zimbrel.qorvel.tv.logo

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.Image
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.serviceLoaderEnabled
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.net.NetClient
import kotlinx.coroutines.CoroutineDispatcher
import okio.Path.Companion.toOkioPath
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Gives the logos, decoded to fit in a square of `px` pixels, less when the render level sets less. */
@Stable
interface LogoLoader {
    /** [logo] if it is in memory, at once. */
    fun cached(logo: Logo, px: Int): ImageBitmap?

    /**
     * [logo] from the memory, the disk or the network; null when it cannot be had. The network is asked after [beforeAsking] alone:
     * cancelled during it, nothing was asked.
     */
    suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit = {}): ImageBitmap?
}

/** [LogoLoader] over Coil, within [budget]. Only one at a time may use [directory]; [close] gives it back. */
internal class CoilLogoLoader(
    private val context: Context,
    net: NetClient,
    ioDispatcher: CoroutineDispatcher,
    directory: File,
    private val budget: LogoBudget,
    downloadLimit: Duration = DOWNLOAD_LIMIT,
    failures: LogoFailures = LogoFailures(),
) : LogoLoader, AutoCloseable {

    /** Without a logger: Coil's would write the requests. */
    val images: ImageLoader = ImageLoader.Builder(context)
        .serviceLoaderEnabled(false)
        .components { add(LogoFetcher.Factory(net, LogoFetcher.Downloads(budget.downloads, downloadLimit), failures)) }
        .memoryCache { MemoryCache.Builder().maxSizeBytes(budget.memoryBytes).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(directory.toOkioPath())
                .maxSizeBytes(budget.diskBytes)
                .cleanupCoroutineContext(ioDispatcher)
                .build()
        }
        .fetcherCoroutineContext(ioDispatcher)
        .decoderCoroutineContext(ioDispatcher)
        .build()

    override fun cached(logo: Logo, px: Int): ImageBitmap? =
        images.memoryCache?.get(MemoryCache.Key(memoryKey(logo, px)))?.image?.asImageBitmap()

    override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? =
        images.execute(request(logo, px, beforeAsking)).image?.asImageBitmap()

    fun request(logo: Logo, px: Int, beforeAsking: suspend () -> Unit = {}): ImageRequest = ImageRequest.Builder(context)
        .data(logo)
        .apply { extras[LogoFetcher.BEFORE_ASKING] = beforeAsking }
        .memoryCacheKey(memoryKey(logo, px))
        .size(bounded(px))
        .scale(Scale.FIT)
        // A smaller logo stays as it is.
        .precision(Precision.INEXACT)
        .build()

    override fun close() {
        // Coil leaves the disk open, and two caches on one folder would damage it.
        images.diskCache?.shutdown()
        images.shutdown()
    }

    private fun bounded(px: Int) = px.coerceIn(1, budget.decodePx)

    private fun memoryKey(logo: Logo, px: Int) = "${logo.key}-${bounded(px)}"

    private fun Image.asImageBitmap(): ImageBitmap = toBitmap().asImageBitmap()

    companion object {
        /** For a whole logo; [NetClient] gives its requests minutes, for the guides. */
        val DOWNLOAD_LIMIT = 15.seconds
    }
}

/** The one [LogoLoader] of the app, made anew when the render level changes; the logos on the disk stay, and what is known of those that failed. */
class Logos(
    private val context: Context,
    private val net: NetClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val directory: File,
) : AutoCloseable {
    private val failures = LogoFailures()
    private var current: Pair<RenderLevel, CoilLogoLoader>? = null

    @Synchronized
    fun at(level: RenderLevel): LogoLoader {
        current?.let { (its, loader) -> if (its == level) return loader }
        close()
        return CoilLogoLoader(context, net, ioDispatcher, directory, LogoBudget.of(level), failures = failures).also { current = level to it }
    }

    @Synchronized
    override fun close() {
        current?.second?.close()
        current = null
    }
}
