package io.github.zimbrel.qorvel.tv.sources

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.tv.channels.BRAND_TAG
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The first screen of a new viewer names the app at its top, as the screens behind it do, and nothing goes under that name. */
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class SourceFormHeaderTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val saved = listOf(SavedSource("panel", "Salon"), SavedSource("list", "Chaînes locales"))

    private fun show(state: SourceState.Editing, language: String = "fr", scale: Float = 1f) =
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme {
                InterfaceLanguage(language) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        SourceScreen(state, SourceFlow(CoroutineScope(Job()), { DataFailure.OTHER }) { awaitCancellation() }, onManage = {}, onBack = {})
                    }
                }
            }
        }

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

    /** Every text and every place the remote reaches starts under the header. */
    private fun assertNothingUnderTheHeader() {
        compose.onAllNodesWithContentDescription("QorveL").fetchSemanticsNodes().single()
        val bottom = compose.onNodeWithTag(BRAND_TAG).fetchSemanticsNode().boundsInRoot.bottom
        // Scrolled out of sight, a node has no bounds: it shows nowhere.
        val shown = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode().all().filter {
            (it.config.getOrNull(SemanticsProperties.Text) != null || it.config.getOrNull(SemanticsProperties.Focused) != null) && !it.boundsInRoot.isEmpty
        }
        assertTrue("something is shown", shown.isNotEmpty())
        shown.forEach { assertTrue("${it.config} starts at ${it.boundsInRoot.top}, the header ends at $bottom", it.boundsInRoot.top >= bottom) }
    }

    @Test
    fun aFirstSourceStartsUnderTheName() {
        show(SourceState.Editing(SourceForm()))
        assertNothingUnderTheHeader()
    }

    @Test
    fun theSavedSourcesToo() {
        show(SourceState.Editing(SourceForm(SourceType.XTREAM), saved))
        assertNothingUnderTheHeader()
    }

    @Test
    fun inLargeTextsToo() {
        show(SourceState.Editing(SourceForm(SourceType.XTREAM), saved), language = "de", scale = 2f)
        assertNothingUnderTheHeader()
    }
}
