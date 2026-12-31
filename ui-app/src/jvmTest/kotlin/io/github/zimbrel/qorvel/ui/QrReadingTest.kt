package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.tv.vault.modulesOf
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Pictures as a camera gives them: the light of each point, line after line. The texts open nothing. */
class QrReadingTest {
    private class Picture(val width: Int, val height: Int, val stride: Int = width, light: Int = 90) {
        val luma = ByteArray(stride * height) { light.toByte() }

        fun draw(text: String, side: Int, left: Int, top: Int, dark: Int = 20, bright: Int = 230, turns: Int = 0): Picture {
            val modules = modulesOf(text)
            val square = side / modules.width
            for (y in 0 until square * modules.height) for (x in 0 until square * modules.width) {
                val last = square * modules.width - 1
                val (u, v) = when (turns) {
                    1 -> y to last - x
                    2 -> last - x to last - y
                    3 -> last - y to x
                    else -> x to y
                }
                luma[(top + y) * stride + left + x] = (if (modules[u / square, v / square]) dark else bright).toByte()
            }
            return this
        }

        fun read() = readQr(luma, stride, width, height)
    }

    @Test
    fun aCodeIsReadWhicheverWayThePhoneIsHeld() {
        for (turns in 0..3) assertEquals(TEXT, Picture(1440, 1080).draw(TEXT, side = 400, left = 700, top = 300, turns = turns).read(), "$turns")
    }

    /** That of a large TV from the other end of a room: a few points for each square. */
    @Test
    fun aSmallCodeFromAfarIsRead() {
        val side = modulesOf(TEXT).width * 3
        assertEquals(TEXT, Picture(1440, 1080).draw(TEXT, side, left = 611, top = 407).read())
    }

    /** The screen is the only light in the room, or a lamp shines on it. */
    @Test
    fun aCodeIsReadInTheDarkAndWithLittleContrast() {
        assertEquals(TEXT, Picture(1280, 960, light = 0).draw(TEXT, side = 300, left = 100, top = 100, dark = 5, bright = 90).read())
        assertEquals(TEXT, Picture(1280, 960, light = 200).draw(TEXT, side = 300, left = 100, top = 100, dark = 150, bright = 240).read())
    }

    /** Some cameras leave room after each line. */
    @Test
    fun theLinesCanBeFurtherApartThanTheyAreLong() = assertEquals(TEXT, Picture(1280, 720, stride = 1344).draw(TEXT, side = 300, left = 900, top = 200).read())

    @Test
    fun aPictureWithoutACodeSaysNothing() {
        assertNull(Picture(640, 480).read())
        val noise = Random(1).nextBytes(640 * 480)
        assertNull(readQr(noise, 640, 640, 480))
        val cut = Picture(640, 480).draw(TEXT, side = 300, left = 100, top = 100)
        cut.luma.fill(90, 0, 640 * 250)
        assertNull(cut.read())
    }

    private companion object {
        /** As long as the code of a TV. */
        val TEXT = "QORVEL:" + "AZaz09-_".repeat(12)
    }
}
