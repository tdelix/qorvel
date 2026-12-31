package io.github.zimbrel.qorvel.mobile

import android.hardware.camera2.CaptureRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The sensor of a phone lies on its side: 4000 by 3000, turned by 90 degrees to be upright. */
class CameraGeometryTest {
    private val sensor = SensorArea(0, 0, 4000, 3000)

    @Test
    fun thePictureIsTurnedAsThePhoneIsHeld() {
        assertEquals(listOf(90, 0, 270, 180), listOf(0, 90, 180, 270).map { turnOf(sensor = 90, display = it) })
        assertEquals("some are the other way up", 270, turnOf(sensor = 270, display = 0))
    }

    @Test
    fun theSizeHasEnoughToReadFromAfarAndNoMoreThanIsReadInAMoment() {
        fun sizeOf(vararg sizes: Pair<Int, Int>) = sizeToRead(sizes.map { (width, height) -> PictureSize(width, height) })
        assertEquals(PictureSize(1440, 1080), sizeOf(4000 to 3000, 1920 to 1080, 1440 to 1080, 1280 to 960, 640 to 480))
        assertEquals(PictureSize(1920, 1080), sizeOf(4000 to 3000, 1920 to 1080, 1280 to 720, 640 to 480))
        assertEquals("an old one", PictureSize(800, 600), sizeOf(800 to 600, 640 to 480))
        assertNull(sizeOf(4000 to 3000))
        assertNull(sizeOf())
    }

    @Test
    fun whatIsCloserStaysInTheMiddle() {
        assertEquals(sensor, closer(sensor, 1f))
        assertEquals(sensor, closer(sensor, 0.5f))
        assertEquals(SensorArea(1000, 750, 2000, 1500), closer(sensor, 2f))
        assertEquals(SensorArea(1010, 770, 2000, 1500), closer(SensorArea(10, 20, 4000, 3000), 2f))
    }

    @Test
    fun aPictureOfOtherProportionsShowsTheMiddleOfTheSensor() {
        assertEquals(sensor, shownOf(sensor, PictureSize(1440, 1080)))
        assertEquals(SensorArea(0, 375, 4000, 2250), shownOf(sensor, PictureSize(1920, 1080)))
        assertEquals(SensorArea(500, 0, 3000, 3000), shownOf(sensor, PictureSize(1080, 1080)))
    }

    /** The corner that is touched, for each way to hold the phone. */
    @Test
    fun theTouchedPointIsFoundOnTheSensor() {
        fun at(x: Float, y: Float, turn: Int) = areaAt(x, y, turn, sensor).let { it.left to it.top }
        val (right, bottom) = 3500 to 2500
        assertEquals(SensorArea(1750, 1250, 500, 500), areaAt(0.5f, 0.5f, 90, sensor))
        assertEquals("the top left of the screen", listOf(0 to 0, 0 to bottom, right to bottom, right to 0), listOf(0, 90, 180, 270).map { at(0f, 0f, it) })
        assertEquals("the top right", listOf(right to 0, 0 to 0, 0 to bottom, right to bottom), listOf(0, 90, 180, 270).map { at(1f, 0f, it) })
        val band = shownOf(sensor, PictureSize(1920, 1080))
        assertEquals("never out of what is shown", 375, areaAt(0f, 0f, 0, band).top)
    }

    /** Some cameras are sharp from a given distance on, and look for nothing. */
    @Test
    fun aCameraThatCannotLookForWhatIsSharpIsLeftAsItIs() {
        val (off, auto, always) = Triple(CaptureRequest.CONTROL_AF_MODE_OFF, CaptureRequest.CONTROL_AF_MODE_AUTO, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        for (isTouched in listOf(true, false)) {
            assertNull(focusOf(emptySet(), isTouched))
            assertNull(focusOf(setOf(off), isTouched))
            assertEquals(always, focusOf(setOf(off, always), isTouched))
            assertEquals(auto, focusOf(setOf(off, auto), isTouched))
        }
        assertEquals(auto, focusOf(setOf(off, auto, always), isTouched = true))
        assertEquals(always, focusOf(setOf(off, auto, always), isTouched = false))
        assertEquals("what a touch makes sharp", listOf(false, false, false, true, true), listOf(emptySet(), setOf(off), setOf(off, always), setOf(off, auto), setOf(auto, always)).map(::focusesOnTouch))
    }
}
