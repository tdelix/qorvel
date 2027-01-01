package io.github.zimbrel.qorvel.tv.player.libvlc

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.RectF
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.util.concurrent.CountDownLatch

/**
 * The surface libVLC draws its subtitles on, read back: they then come and go like those of Media3, and need no view of theirs set up
 * before the stream opens. libVLC draws there only when they change, so this costs nothing between two of them.
 *
 * @param onSubtitles given each of them, on a thread of the reader.
 */
internal class SubtitleReader(private val onSubtitles: (LibVlcSubtitles) -> Unit) {
    private val thread = HandlerThread("vlc-subtitles").apply { start() }
    private val handler = Handler(thread.looper)
    private val reader = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, IMAGES)

    val surface: Surface get() = reader.surface

    init {
        reader.setOnImageAvailableListener({ from -> from.acquireLatestImage()?.use { onSubtitles(it.read()) } }, handler)
    }

    /** Throws away what was drawn and not read yet: it belongs to a stream that is closed. */
    fun forget() {
        val done = CountDownLatch(1)
        handler.post {
            reader.acquireLatestImage()?.close()
            done.countDown()
        }
        done.await()
    }

    fun release() {
        handler.post(reader::close)
        thread.quitSafely()
    }

    private fun Image.read(): LibVlcSubtitles {
        val plane = planes.single()
        val stride = plane.rowStride / plane.pixelStride
        // The bytes R, G, B, A of a pixel, as one number.
        val pixels = plane.buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val shown = shownPart(pixels, stride, width, height) ?: return LibVlcSubtitles.NONE
        val row = IntArray(shown.width)
        val image = Bitmap.createBitmap(shown.width, shown.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until shown.height) {
            pixels.position((shown.top + y) * stride + shown.left)
            pixels.get(row)
            for (x in row.indices) row[x] = (row[x] and GREEN_AND_ALPHA) or ((row[x] and 0xFF) shl 16) or ((row[x] ushr 16) and 0xFF)
            image.setPixels(row, 0, shown.width, 0, y, shown.width, 1)
        }
        val place = RectF(shown.left.toFloat() / width, shown.top.toFloat() / height, (shown.left + shown.width).toFloat() / width, (shown.top + shown.height).toFloat() / height)
        return LibVlcSubtitles(image, place)
    }

    companion object {
        /** Large enough for a text to stay sharp on a TV; libVLC draws at the size it is told of, this one is where it starts. */
        const val WIDTH = 1920
        const val HEIGHT = 1080
        private const val IMAGES = 2
        private const val GREEN_AND_ALPHA = 0xFF00FF00.toInt()
    }
}

/** The smallest part of [pixels] that holds all that is not transparent, null when nothing is: their last byte is the opacity. */
internal fun shownPart(pixels: IntBuffer, stride: Int, width: Int, height: Int): Shown? {
    var left = width
    var right = -1
    var top = -1
    var bottom = -1
    val row = IntArray(width)
    for (y in 0 until height) {
        pixels.position(y * stride)
        pixels.get(row)
        val first = row.indexOfFirst { it ushr 24 != 0 }
        if (first < 0) continue
        if (top < 0) top = y
        bottom = y
        left = minOf(left, first)
        right = maxOf(right, row.indexOfLast { it ushr 24 != 0 })
    }
    return if (top < 0) null else Shown(left, top, right - left + 1, bottom - top + 1)
}

/** A part of an image, in pixels. */
internal data class Shown(val left: Int, val top: Int, val width: Int, val height: Int)
