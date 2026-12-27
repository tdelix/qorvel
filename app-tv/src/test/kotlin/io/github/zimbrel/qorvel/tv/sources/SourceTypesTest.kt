package io.github.zimbrel.qorvel.tv.sources

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A new viewer is told what each type of source asks for. */
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class SourceTypesTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun show(language: String = "fr", scale: Float = 1f, saved: List<SavedSource> = emptyList()) =
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme {
                InterfaceLanguage(language) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        SourceScreen(SourceState.Editing(SourceForm(), saved), SourceFlow(CoroutineScope(Job()), { DataFailure.OTHER }) { awaitCancellation() }, onManage = {}, onBack = {})
                    }
                }
            }
        }

    private fun shown(text: String) = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes()

    /** In the button of its type, whole, on two lines at most. */
    private fun assertSaid(vararg types: Pair<String, String>) = types.forEach { (type, about) ->
        compose.onNode(hasText(type) and hasText(about)).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        val node = shown(about).single()
        compose.runOnIdle { node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
        val layout = layouts.single()
        assertTrue("$about: ${layout.lineCount} lines", layout.lineCount <= 2 && !layout.hasVisualOverflow)
    }

    @Test
    fun eachTypeSaysWhatItAsksFor() {
        show()
        assertSaid(
            "Lien M3U" to "Un lien donné par votre fournisseur",
            "Xtream" to "Une adresse, un nom, un mot de passe",
            "Portail Stalker" to "Un portail et une adresse MAC",
        )
    }

    @Test
    fun wholeInLargeTextsInTheLongestLanguage() {
        show("nl", scale = 2f)
        assertSaid(
            "M3U-link" to "Een link van uw aanbieder",
            "Xtream" to "Een adres, een gebruikersnaam, een wachtwoord",
            "Stalker-portaal" to "Een portaal en een MAC-adres",
        )
    }

    @Test
    fun notOnceASourceIsSaved() {
        show(saved = listOf(SavedSource("panel", "Salon")))
        assertEquals(0, shown("Une adresse, un nom, un mot de passe").size)
        assertEquals(1, shown("Xtream").size)
    }
}
