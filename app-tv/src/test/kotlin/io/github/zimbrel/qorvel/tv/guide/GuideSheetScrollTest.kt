package io.github.zimbrel.qorvel.tv.guide

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.search.SearchScreen
import io.github.zimbrel.qorvel.tv.search.searchSource
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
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

/**
 * The sheet of a programme with a summary longer than the room it has: its title, its hours and its buttons stay, Up and Down read the summary
 * on to its last word, in the guide and in the search, and a short one is left as it was.
 */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class GuideSheetScrollTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val words = List(600) { "mot$it" }
    private val veryLong = words.joinToString(" ") + " dernier"
    private val inTheSheet = hasAnyAncestor(hasTestTag(GUIDE_SHEET_TAG))

    private fun inGuide(summary: String, fontScale: Float) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        GuideScreen(
                            listsOf(GuideSamples.channels, favourites = listOf(12, 4)), ChannelRanking.COUNTRY, GuideSamples.channel(11), null,
                            guideSource(summary = summary), onPlay = { _, _ -> }, onReplay = { _, _, _ -> }, onTop = {}, onFullScreen = {},
                        )
                    }
                }
            }
        }
        rest()
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        rest()
    }

    private fun inSearch(summary: String, fontScale: Float) {
        val samples = listOf(ListedSample(1, "Canal un", "FR", null))
        val source = searchSource(samples = samples, summary = summary) { sample -> listOf(listed(-10 + sample.number, 30, "Film un")) }
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        SearchScreen(listsOf(samples), ChannelRanking.COUNTRY, source, onPlay = {}, onReplay = { _, _ -> }, onTop = {})
                    }
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement("film")
        rest()
        listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter).forEach {
            compose.onNode(isFocused()).performKeyInput { pressKey(it) }
            compose.waitForIdle()
        }
    }

    private fun rest() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun down(times: Int, isGuide: Boolean, key: Key = Key.DirectionDown) = repeat(times) {
        if (isGuide) compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(key) } else compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun bounds(text: String, substring: Boolean = false): Rect =
        compose.onNode(hasText(text, substring = substring) and inTheSheet).fetchSemanticsNode().boundsInRoot

    private fun hasSign() = compose.onAllNodesWithText("Haut et bas", substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun texts() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and inTheSheet)
        .fetchSemanticsNodes().flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }

    /** How far the summary is read on, and how far it goes: the scroll of the sheet, as the screen reader sees it. */
    private fun reading() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and inTheSheet)
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].let { it.value() to it.maxValue() }

    /** The summary reaches its last word with Up and Down, the buttons staying in sight, and comes back to its first. */
    private fun readsToTheLastWord(isGuide: Boolean) {
        val buttons = bounds("Regarder").top
        val sheet = compose.onNodeWithTag(GUIDE_SHEET_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("the sheet stays in the room of the screen: $sheet", sheet.top >= 0f && sheet.bottom <= 540f)
        val (begin, end) = reading()
        assertEquals("it begins at its first word", 0f, begin, 0f)
        assertTrue("the last word is beyond the room it has", end > 0f)
        assertTrue("it says so", hasSign())
        down(2, isGuide)
        assertTrue("a press reads a little on", reading().first > 0f)
        down(80, isGuide)
        assertEquals("to the last word", end, reading().first, 0f)
        assertTrue("under the title and the hours, over the buttons", bounds("dernier", substring = true).bottom <= buttons)
        assertEquals("the buttons did not move", buttons, bounds("Regarder").top, 0f)
        down(80, isGuide, Key.DirectionUp)
        assertEquals("and the first word is back", 0f, reading().first, 0f)
    }

    @Test
    fun theGuideReadsAVeryLongSummaryToItsLastWord() {
        inGuide(veryLong, fontScale = 1f)
        readsToTheLastWord(isGuide = true)
    }

    @Test
    fun theGuideReadsItInLargerTexts() {
        inGuide(veryLong, fontScale = 1.3f)
        readsToTheLastWord(isGuide = true)
    }

    @Test
    fun theSearchReadsAVeryLongSummaryToItsLastWord() {
        inSearch(veryLong, fontScale = 1f)
        readsToTheLastWord(isGuide = false)
    }

    @Test
    fun theSearchReadsItInLargerTexts() {
        inSearch(veryLong, fontScale = 1.3f)
        readsToTheLastWord(isGuide = false)
    }

    /** What the guide always showed: the keys do nothing to it, and no sign of a sequel. */
    @Test
    fun aShortSummaryIsLeftAsItWas() {
        inGuide(GuideSamples.SUMMARY, fontScale = 1f)
        val before = texts()
        val at = bounds(GuideSamples.SUMMARY)
        assertFalse(hasSign())
        down(5, isGuide = true)
        assertEquals(before, texts())
        assertEquals(at, bounds(GuideSamples.SUMMARY))
        compose.onNodeWithTag(GUIDE_SHEET_TAG).assertExists()
    }

    /** Asked for from the banner of the live, the guide opens on the sheet of the programme on air, without a key. */
    @Test
    fun theGuideAskedForTheSheetOpensOnIt() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    GuideScreen(
                        listsOf(GuideSamples.channels, favourites = listOf(12, 4)), ChannelRanking.COUNTRY, GuideSamples.channel(11), null,
                        guideSource(summary = veryLong), onPlay = { _, _ -> }, onReplay = { _, _, _ -> }, onTop = {}, onFullScreen = {}, opensSheet = true,
                    )
                }
            }
        }
        rest()
        compose.onNodeWithTag(GUIDE_SHEET_TAG).assertExists()
        assertTrue(texts().toString(), texts().any { it.contains("Le Quiz du soir") })
    }

    @Test
    fun theSheetOfAScrolledSummaryStillClosesByBack() {
        inGuide(veryLong, fontScale = 1f)
        down(8, isGuide = true)
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.Back) }
        rest()
        assertTrue(compose.onAllNodes(hasTestTag(GUIDE_SHEET_TAG)).fetchSemanticsNodes().isEmpty())
    }
}
