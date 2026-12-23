package io.github.zimbrel.qorvel.tv.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.movies_uncategorised
import io.github.zimbrel.qorvel.resources.settings_section_accounts
import io.github.zimbrel.qorvel.resources.settings_section_appearance
import io.github.zimbrel.qorvel.resources.settings_section_application
import io.github.zimbrel.qorvel.resources.settings_section_help
import io.github.zimbrel.qorvel.resources.settings_section_list
import io.github.zimbrel.qorvel.resources.settings_section_playback
import io.github.zimbrel.qorvel.resources.settings_section_remote
import io.github.zimbrel.qorvel.resources.settings_section_tests
import io.github.zimbrel.qorvel.resources.source_title
import io.github.zimbrel.qorvel.resources.sources_add_guide
import io.github.zimbrel.qorvel.tv.channels.EntryLine
import io.github.zimbrel.qorvel.tv.channels.GroupLineSize
import io.github.zimbrel.qorvel.tv.channels.LineMark
import io.github.zimbrel.qorvel.tv.channels.nameStyle
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.jetbrains.compose.resources.stringResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the app itself writes in the lines of a band is read whole there, in each language, in the fonts of the app, within a margin too. */
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class BandTextTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val ofTheMovies = listOf(Res.string.movies_begun, Res.string.movies_uncategorised)
    private val ofTheSettings = listOf(
        Res.string.settings_section_help, Res.string.settings_section_playback, Res.string.settings_section_list, Res.string.settings_section_appearance,
        Res.string.settings_section_remote, Res.string.settings_section_accounts, Res.string.settings_section_application, Res.string.settings_section_tests,
    )

    private val ofTheSources = listOf(Res.string.source_title, Res.string.sources_add_guide)

    @Test
    fun noWordIsBrokenAndTheUsualSizeIsKept() {
        for (titles in listOf(ofTheMovies, ofTheSettings, ofTheSources)) for (language in TRANSLATED_LANGUAGES) for (scale in listOf(1f, 2f)) for (margin in listOf(0, 3, 5)) {
            val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            activity.get().setContent {
                InterfaceLanguage(language) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density * (1 - 2 * margin / 100f), scale)) {
                        QorvelTheme {
                            val shown = titles.map { stringResource(it) }
                            if (titles == ofTheMovies) Categories(shown) else Sections(shown)
                        }
                    }
                }
            }
            compose.waitForIdle()
            val drawn = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                mutableListOf<TextLayoutResult>().also { results -> compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) } }.single()
            }
            assertEquals(titles.size, drawn.size)
            drawn.forEach { text ->
                val its = text.layoutInput.text.text
                assertFalse("$language $scale $margin: $its is cut", text.hasVisualOverflow || '\u2026' in its)
                for (line in 0..<text.lineCount - 1) assertEquals("$language $scale $margin: $its", ' ', its[text.getLineEnd(line) - 1])
                val size = text.layoutInput.density.fontScale
                if (scale == 1f) assertEquals("$language: $its", 1f, size) else assertTrue("$language: $its at $size", size > 1f)
            }
            // The next one would be read with it.
            activity.pause().stop().destroy()
        }
    }

    @Composable
    private fun Sections(titles: List<String>) = WithBandText(titles) {
        LineColumn(IN_THE_BAND) { titles.forEach { ScreenLine(RenderLevel.STANDARD, isSelected = false, onClick = {}, Modifier, it, isInBand = true) } }
    }

    @Composable
    private fun Categories(titles: List<String>) =
        WithBandText(titles, nameStyle(isUnderCountry = false), ScreenBand.WIDTH - ScreenBand.MARGIN * 2 - GroupLineSize.START - GroupLineSize.END) {
            LineColumn(IN_THE_BAND) { titles.forEach { EntryLine(it, channels = null, LineMark.NONE, RenderLevel.STANDARD, Modifier, wrapsName = true) } }
        }

    private companion object {
        val IN_THE_BAND = Modifier.padding(start = ScreenBand.MARGIN).width(ScreenBand.WIDTH - ScreenBand.MARGIN * 2)
    }
}
