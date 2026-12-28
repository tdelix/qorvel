@file:OptIn(ExperimentalRoborazziApi::class)

package io.github.zimbrel.qorvel.tv.screenshot

import android.graphics.Bitmap
import android.graphics.Color
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** What a comparison accepts and refuses: a rounding of the drawing, nothing else. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotToleranceTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val reference by lazy { File(folder.root, "reference.png") }

    private fun image(color: Int = GREY, vararg others: Pair<Int, Int>): Bitmap =
        Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
            others.forEach { (x, other) -> setPixel(x, 0, other) }
        }

    private fun Bitmap.process(task: RoborazziTaskType) {
        val options = screenshotOptions()
        captureRoboImage(
            reference,
            options.copy(taskType = task, compareOptions = options.compareOptions.copy(outputDirectoryPath = folder.root.path)),
        )
    }

    private fun assertAccepted(image: Bitmap) = image.process(RoborazziTaskType.Verify)

    private fun assertRefused(image: Bitmap) {
        assertThrows(AssertionError::class.java) { image.process(RoborazziTaskType.Verify) }
    }

    @Test
    fun theSameImageIsAccepted() {
        image().process(RoborazziTaskType.Record)
        assertAccepted(image())
    }

    @Test
    fun oneRoundingStepOnEveryChannelOfEveryPixelIsAccepted() {
        image().process(RoborazziTaskType.Record)
        assertAccepted(image(Color.rgb(101, 101, 101)))
        assertAccepted(image(Color.rgb(99, 99, 99)))
    }

    @Test
    fun twoStepsOnOneChannelOfOnePixelAreRefused() {
        image().process(RoborazziTaskType.Record)
        assertRefused(image(GREY, 7 to Color.rgb(102, 100, 100)))
    }

    @Test
    fun anotherSizeIsRefused() {
        image().process(RoborazziTaskType.Record)
        assertRefused(Bitmap.createBitmap(SIZE, SIZE + 1, Bitmap.Config.ARGB_8888).apply { eraseColor(GREY) })
    }

    @Test
    fun aMissingReferenceIsRefusedAndNotWritten() {
        assertRefused(image())
        assertTrue("a comparison must not write the reference", !reference.exists())
    }

    private companion object {
        const val SIZE = 40
        val GREY = Color.rgb(100, 100, 100)
    }
}
