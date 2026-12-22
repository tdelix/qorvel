package io.github.zimbrel.qorvel.tv.live

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.MaterialTheme
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A screen over what plays keeps its own background everywhere but in the window: the black of the picture under it never shows
 * around it. The screen is 960 by 540 at a density of 1.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class InsetBackgroundTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

    private var background = Color.Unspecified

    private fun show(inset: LiveInset?, direction: LayoutDirection = LayoutDirection.Ltr) {
        activity.setContent {
            QorvelTheme {
                background = MaterialTheme.colorScheme.background
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    // What plays under the screen.
                    Box(Modifier.fillMaxSize().background(UNDER)) {
                        Box(Modifier.fillMaxSize().backgroundAround(inset))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertNotEquals("a background of its own", UNDER, background)
    }

    private fun colorAt(x: Int, y: Int): Int = compose.onNode(isRoot()).captureToImage().toPixelMap()[x, y].toArgb()

    @Test
    fun aroundTheWindowOfTheListIsTheBackgroundAndInItWhatPlays() {
        show(LIST_INSET)
        // The window: from 580 to 940 across, 18 to 220 down.
        assertEquals("in the window", UNDER.toArgb(), colorAt(760, 120))
        for ((x, y) in listOf(10 to 10, 560 to 120, 950 to 120, 760 to 10, 760 to 240, 300 to 500)) {
            assertEquals("at $x, $y", background.toArgb(), colorAt(x, y))
        }
    }

    @Test
    fun theWindowOfTheGuideIsOnTheLeftFromRightToLeft() {
        show(GUIDE_INSET, LayoutDirection.Rtl)
        val middle = GUIDE_INSET.end.value.toInt() + GUIDE_INSET.width.value.toInt() / 2
        assertEquals("in the window", UNDER.toArgb(), colorAt(middle, 100))
        assertEquals("on the other side", background.toArgb(), colorAt(959 - middle, 100))
    }

    @Test
    fun withoutAWindowNothingUnderItShows() {
        show(null)
        assertEquals(background.toArgb(), colorAt(760, 120))
    }

    private companion object {
        val UNDER = Color.Black
    }
}
