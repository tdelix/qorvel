package io.github.zimbrel.qorvel.tv.logo

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.toBitmap
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.net.NetClient
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data

/** [Logos] on a PC, which has no context to give. */
fun logosOf(net: NetClient, ioDispatcher: CoroutineDispatcher, directory: File, budgetOf: (RenderLevel) -> LogoBudget = LogoBudget::of, gate: DownloadGate = DownloadGate.Open): Logos =
    Logos(PlatformContext.INSTANCE, net, ioDispatcher, directory, budgetOf, gate)

internal actual fun Image.asImageBitmap(): ImageBitmap = toBitmap().asComposeImageBitmap()

/** A PC has the memory. */
internal actual fun ImageLoader.Builder.inFewerColours(isHalf: Boolean): ImageLoader.Builder = this

internal actual fun isImage(bytes: ByteArray): Boolean = try {
    Data.makeFromBytes(bytes).use { data -> Codec.makeFromData(data).use { it.width > 0 && it.height > 0 } }
} catch (_: IllegalArgumentException) {
    false
}
