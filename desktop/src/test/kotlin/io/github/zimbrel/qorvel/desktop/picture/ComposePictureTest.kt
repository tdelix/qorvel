package io.github.zimbrel.qorvel.desktop.picture

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.sun.jna.Pointer
import io.github.zimbrel.qorvel.tv.player.mpv.written
import kotlin.test.Test
import kotlin.test.assertEquals

class ComposePictureTest {
    private val picture = ComposePicture()

    private fun ComposePicture.fill(width: Int, height: Int, color: Int) = draw(width, height) { address, rowBytes ->
        assertEquals(0, address % 64)
        assertEquals(0, rowBytes % 64)
        for (row in 0 until height) for (column in 0 until width) Pointer(address).setInt(row.toLong() * rowBytes + column * 4, written(color))
        true
    }

    /** What a window of [width] by [height] shows, at a few of its points. */
    private fun painted(width: Int, height: Int, vararg points: Pair<Int, Int>): List<Int> {
        val shown = ImageBitmap(width, height)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(shown), Size(width.toFloat(), height.toFloat())) { with(picture) { paint() } }
        val pixels = shown.toPixelMap()
        return points.map { (x, y) -> pixels[x, y].value.shr(32).toInt() }
    }

    /** Whatever the engine left in the fourth byte of its pixels, as [written] does: read for how much they hide, the picture would not be in its colours. */
    @Test
    fun aPictureIsPaintedInItsColoursAndProportionsInTheMiddle() {
        picture.use {
            it.fill(20, 10, ORANGE)
            assertEquals(listOf(0, ORANGE, ORANGE, 0), painted(100, 100, 50 to 5, 50 to 50, 2 to 30, 50 to 95))
        }
    }

    @Test
    fun aPictureIsCountedOnceHoweverOftenItIsPainted() {
        picture.use {
            painted(10, 10)
            assertEquals(0, it.painted)
            it.fill(4, 4, ORANGE)
            painted(10, 10)
            painted(10, 10)
            assertEquals(1, it.painted)
            // Two come before the window paints: one is not seen.
            it.fill(4, 4, ORANGE)
            it.fill(4, 4, BLUE)
            assertEquals(listOf(BLUE), painted(10, 10, 5 to 5))
            assertEquals(2, it.painted)
        }
    }

    @Test
    fun aPictureNotWrittenLeavesTheOneBefore() {
        picture.use {
            it.fill(4, 4, BLUE)
            it.draw(4, 4) { _, _ -> false }
            assertEquals(listOf(BLUE), painted(10, 10, 5 to 5))
        }
    }

    /** The engine may be drawing its last one as the window goes. */
    @Test
    fun onceClosedNothingIsKept() {
        picture.close()
        picture.fill(4, 4, BLUE)
        assertEquals(listOf(0), painted(10, 10, 5 to 5))
    }

    private companion object {
        const val ORANGE = 0xFFFF8000.toInt()
        const val BLUE = 0xFF0000FF.toInt()
    }
}
