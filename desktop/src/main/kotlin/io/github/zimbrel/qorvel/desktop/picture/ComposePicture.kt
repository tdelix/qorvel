package io.github.zimbrel.qorvel.desktop.picture

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PictureWriter
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.impl.use

/** The picture of an engine as Compose draws it, with whatever Compose puts over it. The engine writes straight into the image that is drawn. */
class ComposePicture : PictureOutput, AutoCloseable {
    /** Read where the picture is painted, for Compose to paint it again. */
    private val version = mutableLongStateOf(0)

    // Drawn on the engine's thread, painted on that of the window.
    private val lock = Any()
    private var image: Image? = null
    private var isClosed = false
    private var isPainted = true

    /** How many different pictures were painted since the start. */
    @Volatile var painted = 0L
        private set

    override fun draw(width: Int, height: Int, writer: PictureWriter) {
        val rowBytes = (width * PIXEL_BYTES + ALIGNMENT - 1) / ALIGNMENT * ALIGNMENT
        val next = Data.makeUninitialized(rowBytes * height + ALIGNMENT).use { memory ->
            val address = memory.writableData()
            val skipped = ((ALIGNMENT - address % ALIGNMENT) % ALIGNMENT).toInt()
            if (!writer.write(address + skipped, rowBytes)) return
            // Neither copies: the image keeps the memory for as long as something draws it.
            memory.makeSubset(skipped, rowBytes * height).use { pixels ->
                // Its fourth byte is anything: read for how much a pixel hides, as with the other colours of 4 bytes, it may turn the picture white.
                Image.makeRaster(ImageInfo(width, height, ColorType.RGB_888X, ColorAlphaType.OPAQUE), pixels, rowBytes)
            }
        }
        synchronized(lock) {
            if (isClosed) return next.close()
            image?.close()
            image = next
            isPainted = false
        }
        version.longValue++
    }

    /** Paints the picture as large as it fits, in its proportions. */
    fun DrawScope.paint() {
        version.longValue
        synchronized(lock) {
            val image = image ?: return
            val scale = minOf(size.width / image.width, size.height / image.height)
            val width = image.width * scale
            val height = image.height * scale
            val place = Rect.makeXYWH((size.width - width) / 2, (size.height - height) / 2, width, height)
            drawIntoCanvas {
                it.skiaCanvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), place, SamplingMode.LINEAR, null, true)
            }
            if (!isPainted) {
                isPainted = true
                painted++
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            isClosed = true
            image?.close()
            image = null
        }
    }

    private companion object {
        const val PIXEL_BYTES = 4
        const val ALIGNMENT = 64
    }
}

@Composable
fun PictureView(picture: ComposePicture, modifier: Modifier = Modifier) = Canvas(modifier) { with(picture) { paint() } }
