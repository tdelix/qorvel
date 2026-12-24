package io.github.zimbrel.qorvel.tv.guide

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.groundOf
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.search.SearchScreen
import io.github.zimbrel.qorvel.tv.search.searchSource
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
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

/** What the sheet of a programme says of its kind: the first category its guide gives, as written there, under its title. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class GuideSheetTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val samples = listOf(ListedSample(1, "Canal un", "FR", null), ListedSample(2, "Canal deux", "FR", null))

    /** Opens the sheet of the [line]th programme on air found for `film`: "Film un" has categories, "Film deux" none. */
    private fun openSheet(line: Int): List<String> {
        val source = searchSource(
            samples = samples,
            categories = { if (it.title == "Film un") listOf("Série", "Policier") else emptyList() },
        ) { sample -> listOf(listed(-10 + sample.number, 30, if (sample.number == 1) "Film un" else "Film deux")) }
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { SearchScreen(listsOf(samples), ChannelRanking.COUNTRY, source, onPlay = {}, onReplay = { _, _ -> }, onTop = {}) } }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement("film")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        (listOf(Key.DirectionDown) + List(line) { Key.DirectionDown } + Key.DirectionCenter).forEach {
            compose.onNode(isFocused()).performKeyInput { pressKey(it) }
            compose.waitForIdle()
        }
        return compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and hasAnyAncestor(hasTestTag(GUIDE_SHEET_TAG)))
            .fetchSemanticsNodes().flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }
    }

    @Test
    fun theSheetShowsTheFirstCategoryOfTheProgrammeUnderItsTitle() {
        val texts = openSheet(line = 1)
        assertEquals(texts.toString(), "Série", texts[texts.indexOf("Film un") + 1])
        assertTrue(texts.toString(), "Policier" !in texts)
    }

    @Test
    fun aProgrammeWithoutCategoryShowsNone() {
        val texts = openSheet(line = 2)
        assertTrue(texts.toString(), texts[texts.indexOf("Film deux") + 1].contains("min"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theButtonUnderTheRemoteIsFilled() {
        openSheet(line = 1)
        assertEquals(CadranColors.DefaultAccent, compose.groundOf(compose.onNode(isSelected() and hasAnyAncestor(hasTestTag(GUIDE_SHEET_TAG)))))
    }
}
