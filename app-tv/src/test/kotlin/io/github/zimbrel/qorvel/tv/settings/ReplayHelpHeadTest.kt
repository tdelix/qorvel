package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the help says of the bar of a replay, above its lines, is read whole, Back last: beside a channel that plays too, and in large texts. */
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class ReplayHelpHeadTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val page = gestureHelp(RemoteMapping(), hasMovies = true).single { it.tab == HelpTab.REPLAY }

    @Test
    fun nothingSaidOfTheBarIsCut() {
        for (language in TRANSLATED_LANGUAGES) for (scale in listOf(1f, 2f)) for (hasInset in listOf(true, false)) {
            val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            activity.get().setContent {
                InterfaceLanguage(language) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        QorvelTheme { WithBoundedText { Column(Modifier.width(helpWidth(hasInset))) { HeadLines(page.head()) } } }
                    }
                }
            }
            compose.waitForIdle()
            val drawn = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                val results = mutableListOf<TextLayoutResult>()
                compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
                results.single()
            }
            assertTrue("$language: the bar, then Back", drawn.size >= 2)
            val cut = drawn.filter { it.hasVisualOverflow || it.isLineEllipsized(0) }.map { it.layoutInput.text.text }
            assertEquals("$language, texts at $scale, ${if (hasInset) "beside" else "without"} the window", emptyList<String>(), cut)
            // The next one would be read with it.
            activity.pause().stop().destroy()
        }
    }
}
