package io.github.zimbrel.qorvel.tv.ui.language

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_help_channels
import io.github.zimbrel.qorvel.resources.load_error_answer
import io.github.zimbrel.qorvel.resources.settings_remote_key_left
import io.github.zimbrel.qorvel.resources.settings_remote_key_right
import io.github.zimbrel.qorvel.resources.source_title
import io.github.zimbrel.qorvel.tv.ADDRESS_FIELD_TAG
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.QorvelApp
import io.github.zimbrel.qorvel.tv.channels.channelRow
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.tag
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/** No text is cut when the screens are laid out from right to left, in any of the five languages. */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class RtlOverflowTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private fun show(graph: AppGraph) = Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
        val tag by graph.language.tag.collectAsState()
        InterfaceLanguage(tag) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { QorvelTheme { QorvelApp(graph, "") } }
        }
    }

    /** Right to left, the programmes are on the left of the channels, and the groups on their right. */
    private suspend fun helpOfTheChannels() =
        getString(Res.string.list_help_channels, getString(Res.string.settings_remote_key_left), getString(Res.string.settings_remote_key_right))

    private fun await(matcher: SemanticsMatcher) = compose.waitUntilExactlyOneExists(matcher, TIMEOUT_MS)

    private fun press(text: String) = press(hasText(text))

    private fun press(matcher: SemanticsMatcher) {
        compose.onNode(matcher).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** Shows the interface in [language] and waits for [shown], read in that language. */
    private fun choose(graph: AppGraph, language: String, shown: suspend () -> String) {
        runBlocking { graph.chooseLanguage(language).await() }
        compose.waitUntil(TIMEOUT_MS) { Locale.getDefault().language == language }
        await(hasText(runBlocking { shown() }))
    }

    private fun assertNothingIsCut(graph: AppGraph, screen: String, atLeast: Int, shown: suspend () -> String) = TRANSLATED_LANGUAGES.forEach { language ->
        choose(graph, language, shown)
        val measured = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapNotNull { node ->
                val results = mutableListOf<TextLayoutResult>()
                compose.runOnUiThread { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results) }
                results.firstOrNull()
            }
        assertTrue("$screen in $language: ${measured.size} texts measured", measured.size >= atLeast)
        assertTrue("$screen in $language is not laid out from the right", measured.all { it.layoutInput.layoutDirection == LayoutDirection.Rtl })
        assertEquals("$screen in $language", emptyList<String>(), measured.filter { it.hasVisualOverflow }.map { it.layoutInput.text.text })
    }

    @Test
    fun theEntryOfEachTypeOfSource() {
        val graph = app.start()
        show(graph)
        await(hasTestTag(ADDRESS_FIELD_TAG))
        assertNothingIsCut(graph, "M3U", atLeast = 6) { getString(Res.string.source_title) }

        // Each type is chosen by its English name.
        choose(graph, "en") { "Add a source" }
        press("Xtream")
        await(hasTestTag(SourceField.PASSWORD.tag))
        assertNothingIsCut(graph, "Xtream", atLeast = 8) { getString(Res.string.source_title) }

        choose(graph, "en") { "Add a source" }
        press("Stalker portal")
        await(hasTestTag(SourceField.MAC.tag))
        assertNothingIsCut(graph, "Stalker", atLeast = 8) { getString(Res.string.source_title) }
    }

    @Test
    fun theListAndTheFailureOfThePlayer() {
        app.servePortal()
        app.answer("/portal.php#create_link", """{"js":false}""")
        val graph = app.start()
        runBlocking {
            val resolved = SourceEntry.Stalker(app.address("/portal.php"), MAC, "").resolve()
            graph.sources.await().add("Portal", resolved.addresses.single(), resolved.secrets)
        }
        show(graph)
        await(channelRow("Delta"))
        assertNothingIsCut(graph, "list", atLeast = 3) { helpOfTheChannels() }

        choose(graph, "en") { helpOfTheChannels() }
        press(channelRow("Delta"))
        await(hasText("The server does not answer as expected.", substring = true))
        assertNothingIsCut(graph, "player", atLeast = 1) { getString(Res.string.load_error_answer) }
    }
}
