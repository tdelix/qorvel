package io.github.zimbrel.qorvel.tv.search

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.device.SearchHistory
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.guide.listed
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** The last searches under the text that is empty, and what makes one. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class SearchRecentTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val samples = listOf(ListedSample(1, "Alpha Info", "BE", "news"), ListedSample(2, "Arena", "FR", "sport"))
    private val searches = SampleSearches("rugby", "alpha", "météo")
    private val led = mutableListOf<String>()
    private lateinit var activity: ActivityController<ComponentActivity>

    private fun show(history: SearchHistory = searches.history, direction: LayoutDirection = LayoutDirection.Ltr) {
        val source = searchSource(samples = samples, movies = FakeMovieSearch(listOf("Alphonse")), series = FakeMovieSearch(listOf("Alphabet")), history = history) { if (it.number == 2) listOf(listed(-10, 30, "Alpha en direct")) else emptyList() }
        val lists = listsOf(samples)
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        SearchScreen(
                            lists, ChannelRanking.COUNTRY, source, onPlay = { led += "play ${it.key}" }, onReplay = { _, _ -> }, onTop = { led += "top" },
                            onMovie = { led += "movie ${it.title}" }, onSeries = { led += "series ${it.title}" },
                        )
                    }
                }
            }
        }
        activity.windowFocusChanged(true)
        rest()
    }

    private fun rest() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun type(text: String) {
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement(text)
        rest()
    }

    private fun press(key: Key, millis: Long = 50) = press(listOf(key), millis)

    private fun press(keys: List<Key>, millis: Long = 50) = keys.forEach {
        compose.onNode(isFocused()).performKeyInput { pressKey(it, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun textOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    private fun selected() = textOf(LIST_CURSOR_TAG)

    private fun hasCursor() = compose.onAllNodesWithTag(LIST_CURSOR_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun isMenuShown() = compose.onAllNodesWithTag(MENU_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun isAsked() = compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()

    private fun exists(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun typed() = compose.onNodeWithTag(SEARCH_TEXT_TAG).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun spoken() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() }

    private fun toClear() = press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown))

    @Test
    fun theLastSearchesAreUnderTheEmptyTextAndGoWithTheFirstLetter() {
        show()
        for (shown in listOf("Recherches récentes", "rugby", "alpha", "météo", "Tout effacer", "Bas : recherches récentes")) assertTrue(shown, exists(shown))
        assertFalse(exists("Saisissez au moins"))
        assertFalse("the remote is on the text", hasCursor())
        type("r")
        assertFalse(exists("rugby"))
        type("")
        assertTrue(exists("rugby"))
    }

    @Test
    fun withoutAnyTheScreenIsAsBefore() {
        show(SampleSearches().history)
        assertTrue(exists("Saisissez au moins"))
        assertFalse(exists("Recherches récentes"))
        assertFalse(exists("Tout effacer"))
        press(Key.DirectionDown)
        assertFalse(hasCursor())
    }

    /** Neither the list nor the message that stands for it. */
    @Test
    fun nothingIsSaidUntilTheyAreRead() {
        val read = MutableSharedFlow<List<String>>(replay = 1)
        val asked = SampleSearches().history
        show(SearchHistory(read, asked.add, asked.remove, asked.clear))
        assertFalse(exists("Saisissez au moins") || exists("Recherches récentes"))
        read.tryEmit(emptyList())
        rest()
        assertTrue(exists("Saisissez au moins"))
    }

    @Test
    fun theKeysGoThroughThemAndEachLineIsToldWithItsHelp() {
        show()
        press(Key.DirectionDown)
        assertEquals("rugby", selected())
        assertTrue("rugby" in spoken())
        assertTrue(exists("OK : relancer · OK long : menu"))
        toClear()
        assertEquals("Tout effacer", selected())
        assertTrue("Tout effacer" in spoken())
        assertTrue(exists("OK : tout effacer"))
        press(Key.DirectionUp)
        assertEquals("météo", selected())
        back()
        assertFalse(hasCursor())
        press(listOf(Key.DirectionDown, Key.DirectionUp))
        assertFalse(hasCursor())
        assertEquals(emptyList<String>(), led)
        press(listOf(Key.DirectionDown, Key.DirectionLeft))
        assertEquals(listOf("top"), led)
        assertEquals(emptyList<String>(), searches.asked.toList())
    }

    @Test
    fun fromRightToLeftTheOtherArrowGoesToTheMenu() {
        show(direction = LayoutDirection.Rtl)
        press(listOf(Key.DirectionDown, Key.DirectionLeft))
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionRight)
        assertEquals(listOf("top"), led)
    }

    /** The remote is on what it found as soon as it is there, and nothing of it is opened. */
    @Test
    fun okDoesASearchAgain() {
        show()
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))
        rest()
        assertEquals("alpha", typed())
        assertEquals("Alpha en direct", selected())
        assertEquals(listOf("add alpha"), searches.asked.toList())
        assertEquals("the last one again", listOf("alpha", "rugby", "météo"), searches.kept.value)
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun aLongOkOpensTheMenuThatTakesItOutAndDoesNotDoItAgain() {
        show()
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        press(Key.DirectionCenter, millis = 700)
        assertTrue(isMenuShown())
        assertEquals("", typed())
        assertEquals("Retirer de l’historique", textOf(MENU_CURSOR_TAG))
        assertTrue(exists("OK : choisir · Gauche ou Retour : fermer"))
        back()
        assertFalse(isMenuShown())
        assertEquals("alpha", selected())

        press(Key.DirectionCenter, millis = 700)
        press(Key.DirectionCenter)
        assertFalse(isMenuShown())
        assertEquals(listOf("remove alpha"), searches.asked.toList())
        assertEquals("the next one", "météo", selected())
        assertTrue("Recherche retirée, météo" in spoken())
        press(Key.DirectionCenter, millis = 700)
        press(Key.DirectionCenter)
        assertEquals("the one before", "rugby", selected())
        press(Key.DirectionCenter, millis = 700)
        press(Key.DirectionCenter)
        assertFalse("the text", hasCursor())
        assertTrue(spoken().any { it.startsWith("Recherche retirée, ") })
        assertEquals("", typed())
    }

    @Test
    fun theyAllGoOnceThatIsConfirmed() {
        show()
        toClear()
        press(Key.DirectionCenter, millis = 700)
        assertFalse("held, it asks for nothing", isAsked() || isMenuShown())
        press(Key.DirectionCenter)
        assertTrue(isAsked())
        assertTrue(exists("Effacer toutes les recherches de ce profil ?"))
        // The remote is on giving up.
        compose.onNode(isFocused() and hasAnyAncestor(isDialog())).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertFalse(isAsked())
        assertEquals(emptyList<String>(), searches.asked.toList())
        assertEquals("Tout effacer", selected())

        press(Key.DirectionCenter)
        compose.onNode(isFocused() and hasAnyAncestor(isDialog())).performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertFalse(isAsked())
        assertEquals(listOf("clear"), searches.asked.toList())
        assertFalse(hasCursor())
        assertTrue(spoken().any { it.startsWith("Recherches effacées") })
    }

    @Test
    fun whatIsOnlyTypedIsNoSearch() {
        show()
        for (text in listOf("al", "alp", "alph")) type(text)
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionUp, Key.DirectionUp))
        assertEquals(emptyList<String>(), searches.asked.toList())
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performImeAction()
        compose.waitForIdle()
        assertEquals(listOf("add alph"), searches.asked.toList())
    }

    /** What [keys] lead to from the text, among what was found, is opened as [opened] tells. */
    private fun makesASearch(keys: List<Key>, opened: List<String>) {
        show()
        type("alph")
        press(keys)
        assertEquals(emptyList<String>(), searches.asked.toList())
        press(Key.DirectionCenter)
        assertEquals(listOf("add alph"), searches.asked.toList())
        assertEquals(opened, led)
    }

    @Test
    fun theSheetOfAProgrammeMakesItASearch() = makesASearch(listOf(Key.DirectionDown, Key.DirectionDown), opened = emptyList())

    @Test
    fun aMovieOpenedMakesItASearch() = makesASearch(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionDown), opened = listOf("movie Alphonse"))

    @Test
    fun aSeriesOpenedMakesItASearch() = makesASearch(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionRight, Key.DirectionDown), opened = listOf("series Alphabet"))

    @Test
    fun aChannelWatchedMakesItASearch() = makesASearch(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionRight), opened = listOf("play 1"))

    @Test
    fun aScreenReaderDoesTheSameOnAnyLine() {
        show()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick) and hasText("météo")).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertTrue(isMenuShown())
        back()
        assertEquals("météo", selected())
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick) and hasText("alpha")).performSemanticsAction(SemanticsActions.OnClick)
        rest()
        assertEquals("alpha", typed())
        assertEquals("Alpha en direct", selected())
    }
}
