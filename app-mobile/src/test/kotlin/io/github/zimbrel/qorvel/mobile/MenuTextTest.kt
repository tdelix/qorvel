package io.github.zimbrel.qorvel.mobile

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.WITHOUT_TITLES
import io.github.zimbrel.qorvel.ui.live.MainFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The names of the menu in French, on a narrow phone, in the texts of the device: measured with the real font. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "fr-rFR-w360dp-h740dp", application = Application::class)
class MenuTextTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val activity by lazy { Robolectric.buildActivity(ComponentActivity::class.java).setup().get() }

    private fun names(fontScale: Float, entries: List<MainEntry>): List<TextLayoutResult> {
        RuntimeEnvironment.setFontScale(fontScale)
        activity.setContent { UiAppTheme { MainFrame(MainEntry.SEARCH, {}, entries = entries) {} } }
        compose.waitForIdle()
        val tabs = compose.onAllNodes(isSelectable())
        return List(entries.size) { tabs[it].layout() }
    }

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult = mutableListOf<TextLayoutResult>().also { fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()

    @Test
    fun theyAreWholeAndInTheirSizeAt130Percent() {
        val names = names(1.3f, WITHOUT_TITLES)
        assertTrue(names.map { it.layoutInput.text.text }.toString(), names.any { it.layoutInput.text.text == "Rechercher" })
        // Two by two they have all the room they want. The style says 12 sp even where the name was made smaller: its width tells.
        val roomy = (names(1.3f, listOf(MainEntry.TV, MainEntry.SEARCH)) + names(1.3f, listOf(MainEntry.GUIDE, MainEntry.SETTINGS))).associate { it.layoutInput.text.text to it.multiParagraph.maxIntrinsicWidth }
        names.forEach {
            assertEquals("${it.layoutInput.text}: its size", roomy.getValue(it.layoutInput.text.text), it.multiParagraph.maxIntrinsicWidth, 0.5f)
            assertEquals("${it.layoutInput.text}: a line", 1, it.lineCount)
            assertTrue("${it.layoutInput.text}: whole", !it.hasVisualOverflow && it.getLineEnd(0, visibleEnd = true) == it.layoutInput.text.length)
        }
    }

    /** The movies and the series are one name there. */
    @Test
    fun theyAreWholeInTheLargestTextsToo() = names(2f, MainEntry.entries - MainEntry.SERIES).forEach {
        assertTrue("${it.layoutInput.text}: whole", !it.hasVisualOverflow && it.getLineEnd(0, visibleEnd = true) == it.layoutInput.text.length)
    }
}
