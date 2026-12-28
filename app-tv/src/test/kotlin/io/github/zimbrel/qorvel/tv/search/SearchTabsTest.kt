package io.github.zimbrel.qorvel.tv.search

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.guide.GuideSamples
import io.github.zimbrel.qorvel.tv.guide.listed
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The five tabs of what is found are read whole in each language, in the fonts of the app. */
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class SearchTabsTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    /** The labels of the tabs, and those of them that are cut, with [TWELVE] in each. */
    private fun tabs(language: String, scale: Float = 1f): Pair<List<String>, List<String>> {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        SearchScreen(listsOf(GuideSamples.channels), ChannelRanking.COUNTRY, twelveOfEach(), onPlay = {}, onReplay = { _, _ -> }, onTop = {})
                    }
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement("quiz")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        val drawn = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and hasAnyAncestor(isTab), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
            val results = mutableListOf<TextLayoutResult>()
            compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
            results.single()
        }
        // The next one would be read with it.
        activity.pause().stop().destroy()
        fun List<TextLayoutResult>.labels() = map { it.layoutInput.text.text }
        return drawn.labels() to drawn.filter { it.hasVisualOverflow || it.isLineEllipsized(0) }.labels()
    }

    @Test
    fun theChosenTabAloneSaysHowMuchItHolds() = assertEquals(listOf("Jetzt (12)", "Replay", "Später", "Filme", "Serien"), tabs("de").first)

    @Test
    fun noTabIsCutInAnyLanguageNorInLargeTexts() = TRANSLATED_LANGUAGES.forEach { language ->
        listOf(1f, 2f).forEach { scale -> assertEquals("$language at $scale", emptyList<String>(), tabs(language, scale).second) }
    }

    /** One had but its share of the row, and what the others left was lost. */
    @Test
    fun aTabHasTheRoomTheOthersLeave() = assertEquals(listOf(90, 30, 60), widthsWithin(200, listOf(90, 30, 60)))

    /** More than fits: the long ones give way, and the short ones stay whole. */
    @Test
    fun withoutTheRoomTheWidestAloneGiveWay() = assertEquals(listOf(50, 20, 50, 30), widthsWithin(150, listOf(90, 20, 60, 30)))
}

private const val TWELVE = 12

/** [TWELVE] programmes on, as many to see again and to come, and as many movies and series, all called a quiz. */
internal fun twelveOfEach() = (1..TWELVE).map { "Quiz $it" }.let { names ->
    searchSource(movies = FakeMovieSearch(names), series = FakeMovieSearch(names)) { sample ->
        if (sample.number != 11) emptyList() else names.flatMap { listOf(listed(-1_500, -1_470, it), listed(-11, 19, it), listed(1_429, 1_459, it)) }
    }
}
