package io.github.zimbrel.qorvel.tv.channels

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The sign and the name at the top of the screens: the logo's own colours, one name read aloud, never mirrored. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "fr-w960dp-h540dp-land-television-xhdpi")
class BrandTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var colors by mutableStateOf(ChosenColors())
    private var direction by mutableStateOf(LayoutDirection.Ltr)

    private fun show() = Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
        QorvelTheme(colors) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.fillMaxSize()) { Brand(Modifier.padding(start = 32.dp, top = 22.dp)) }
            }
        }
    }

    private fun brand() = compose.onNodeWithTag(BRAND_TAG)

    private fun picture() = brand().captureToImage().toPixelMap().let { map -> List(map.width * map.height) { map[it % map.width, it / map.width] } }

    @Test
    fun itIsReadAloudAsTheNameOfTheAppInOnePiece() {
        show()
        compose.onAllNodesWithContentDescription("QorveL").assertCountEquals(1)
        compose.onAllNodesWithText("QorveL", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).assertCountEquals(0)
        assertEquals("QorveL", brand().fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.single())
    }

    /** Clear of the profile in use, at 175 dp on the list. */
    @Test
    fun itHasTheHeightOfTheSignAndStaysNarrow() {
        show()
        val bounds = brand().getBoundsInRoot()
        assertEquals(22f, (bounds.bottom - bounds.top).value, 0.5f)
        assertTrue("${bounds.right}", (bounds.right - bounds.left).value <= 130f)
        assertTrue("${bounds.right}", bounds.right.value < 175f)
    }

    @Test
    fun theAccentChosenChangesNothingOfIt() {
        show()
        compose.waitForIdle()
        val first = picture()
        colors = ChosenColors(ACCENTS[8], CadranBackground.DEFAULT)
        compose.waitForIdle()
        assertEquals("another accent", first, picture())
        colors = ChosenColors(ACCENTS[3], CadranBackground.DEFAULT)
        compose.waitForIdle()
        assertEquals("a third one", first, picture())
    }

    /** From right to left, only its place changes. */
    @Test
    fun fromRightToLeftItMovesButIsNotMirrored() {
        show()
        compose.waitForIdle()
        val first = picture()
        direction = LayoutDirection.Rtl
        compose.waitForIdle()
        val root = compose.onRoot().getBoundsInRoot()
        val bounds = brand().getBoundsInRoot()
        assertEquals(root.right.value - 32f, bounds.right.value, 0.5f)
        // Drawn at another place, a pixel may be rounded otherwise by one step; mirrored, half of them would change.
        val moved = picture()
        assertEquals(first.size, moved.size)
        first.indices.forEach { i ->
            val (a, b) = first[i] to moved[i]
            assertTrue("pixel $i: ${a} and ${b}", maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue), abs(a.alpha - b.alpha)) <= 2 / 255f)
        }
    }
}
