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
import coil3.request.allowRgb565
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

    /** Whether [logo] could not be had, and is not to be asked for now. */
    fun isMissing(logo: Logo): Boolean = false
}

/** [LogoLoader] over Coil, within [budget]. Only one at a time may use [directory]; [close] gives it back. */
internal class CoilLogoLoader(
    private val context: Context,
    net: NetClient,
    ioDispatcher: CoroutineDispatcher,
    directory: File,
    private val budget: LogoBudget,
    downloadLimit: Duration = DOWNLOAD_LIMIT,
    private val failures: LogoFailures = LogoFailures(),
    gate: DownloadGate = DownloadGate.Open,
) : LogoLoader, AutoCloseable {

    /** Without a logger: Coil's would write the requests. */
    val images: ImageLoader = ImageLoader.Builder(context)
        .serviceLoaderEnabled(false)
        .components { add(LogoFetcher.Factory(net, LogoFetcher.Downloads(budget.downloads, downloadLimit, gate), failures)) }
        .memoryCache { MemoryCache.Builder().maxSizeBytes(budget.memoryBytes).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(directory.toOkioPath())
                .maxSizeBytes(budget.diskBytes)
                .cleanupCoroutineContext(ioDispatcher)
                .build()
        }
        .allowRgb565(budget.inHalf)
        .fetcherCoroutineContext(ioDispatcher)
        .decoderCoroutineContext(ioDispatcher)
        .build()

    override fun cached(logo: Logo, px: Int): ImageBitmap? =
        images.memoryCache?.get(MemoryCache.Key(memoryKey(logo, px)))?.image?.asImageBitmap()

    override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? =
        images.execute(request(logo, px, beforeAsking)).image?.asImageBitmap()

    override fun isMissing(logo: Logo): Boolean = failures.holdsBack(logo)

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

/**
 * The one [LogoLoader] of the app for the pictures in [directory], made anew when the render level changes; those on the disk stay, and
 * what is known of those that failed.
 */
class Logos internal constructor(
    private val context: Context,
    private val net: NetClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val directory: File,
    private val budgetOf: (RenderLevel) -> LogoBudget = LogoBudget::of,
    private val gate: DownloadGate = DownloadGate.Open,
) : AutoCloseable {
    private val failures = LogoFailures()
    private var current: Pair<RenderLevel, CoilLogoLoader>? = null

    @Synchronized
    fun at(level: RenderLevel): LogoLoader {
        current?.let { (its, loader) -> if (its == level) return loader }
        close()
        return CoilLogoLoader(context, net, ioDispatcher, directory, budgetOf(level), failures = failures, gate = gate).also { current = level to it }
    }

    /** Gives back the memory of those that are read; they come from the disk again. */
    @Synchronized
    fun clearMemory() {
        current?.second?.images?.memoryCache?.clear()
    }

    @Synchronized
    override fun close() {
        current?.second?.close()
        current = null
    }
}
