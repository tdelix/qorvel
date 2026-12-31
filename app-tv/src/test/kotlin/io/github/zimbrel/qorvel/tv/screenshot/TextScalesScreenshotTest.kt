package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** A screenshot does not depend on the text scales asked for by those before it in the same JVM. */
class TextScalesScreenshotTest : ScreenshotTest() {

    /** The menu of the list in German, in large texts, then the sections of the settings. */
    @Test
    fun aScaleNearIsForgotten() = isForgotten(before = 1.2144032f)

    @Test
    fun aScaleOfTheSameHundredthIsForgotten() = isForgotten(before = 1.189f)

    private fun isForgotten(before: Float) {
        TextScales.forget()
        val alone = textAt(DRAWN)
        TextScales.forget()
        textAt(before)
        assertNotEquals("Compose no longer draws one from the other: nothing is left to forget", alone, textAt(DRAWN), 0.01f)
        TextScales.forget()
        textAt(before)

        var drawn = 0f
        show { drawn = with(Density(LocalDensity.current.density, DRAWN)) { TEXT.toPx() } }
        compose.waitForIdle()

        assertEquals(alone, drawn, 0f)
    }

    private fun textAt(scale: Float) = with(Density(density = 2f, fontScale = scale)) { TEXT.toPx() }

    private companion object {
        const val DRAWN = 1.1822147f
        val TEXT = 15.sp
    }
}
