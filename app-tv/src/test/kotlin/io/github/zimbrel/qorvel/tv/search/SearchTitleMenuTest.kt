package io.github.zimbrel.qorvel.tv.search

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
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
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.NOTHING_CHANGES
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.movies.SampleOwnLists
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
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

/** The menu of a movie or of a series that was found: what that of its poster does with the lists of the profile. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class SearchTitleMenuTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val samples = listOf(ListedSample(1, "Alpha Info", "BE", "news"), ListedSample(2, "Arena", "FR", "sport"))
    private var lists by mutableStateOf(listsOf(samples))
    private val led = mutableListOf<String>()
    private val ofMovies = SampleOwnLists(listOf(foundTitle("Alphonse")), "Soirée" to listOf(foundTitle("Alphabet")), "Hiver" to emptyList())
    private val ofSeries = SampleOwnLists(emptyList(), "Du dimanche" to listOf(foundTitle("Alpha la série"), foundTitle("Autre")), "À finir" to listOf(foundTitle("Autre"), foundTitle("Encore")))
    private val movies = FakeMovieSearch(listOf("Alpha", "Alphabet", "Alphonse"), ofMovies)
    private val series = FakeMovieSearch(listOf("Alpha la série"), ofSeries)
    private lateinit var activity: ActivityController<ComponentActivity>

    private fun show(movies: FakeMovieSearch = this.movies, series: FakeMovieSearch = this.series, text: String = "alph", inset: LiveInset? = null, direction: LayoutDirection = LayoutDirection.Ltr, organizer: ListOrganizer = NOTHING_CHANGES) {
        val source = searchSource(samples = samples, organizer = organizer, movies = movies, series = series) { emptyList() }
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        SearchScreen(
                            lists, ChannelRanking.COUNTRY, source, onPlay = { led += "play ${it.key}" }, onReplay = { _, _ -> }, onTop = { led += "close" }, inset = inset,
                            onMovie = { led += "movie ${it.title}" }, onMovies = { led += "movies" }, onSeries = { led += "series ${it.title}" }, onAllSeries = { led += "all series" },
                        )
                    }
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement(text)
        rest()
    }

    private fun rest() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun press(vararg keys: Any, millis: Long = 50) = keys.forEach {
        compose.onNode(isFocused()).performKeyInput { pressKey(it as Key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun holdOk() = press(Key.DirectionCenter, millis = 700)

    private fun back() {
        compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun textOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    private fun selected() = textOf(LIST_CURSOR_TAG)

    private fun isMenuShown() = compose.onAllNodesWithTag(MENU_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun exists(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun spoken() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() }

    /** From the text, by the tabs. */
    private fun goTo(name: String, inTab: Int = 0) {
        press(Key.DirectionDown)
        repeat(inTab) { press(Key.DirectionRight) }
        press(Key.DirectionDown)
        repeat(3) { if (selected() != name) press(Key.DirectionDown) }
        assertEquals(name, selected())
    }

    private fun entries(): List<String> = buildList {
        while (lastOrNull() != textOf(MENU_CURSOR_TAG)) {
            add(textOf(MENU_CURSOR_TAG))
            press(Key.DirectionDown)
        }
    }

    private fun choose(entry: String) {
        repeat(6) { if (textOf(MENU_CURSOR_TAG) != entry) press(Key.DirectionDown) }
        assertEquals(entry, textOf(MENU_CURSOR_TAG))
        press(Key.DirectionCenter)
        compose.waitForIdle()
    }

    private fun name(text: String) {
        val field = hasSetTextAction() and hasAnyAncestor(isDialog())
        compose.waitUntil(5_000) { compose.onAllNodes(field).fetchSemanticsNodes().size == 1 }
        compose.onNode(field).performTextReplacement(text)
        compose.onNode(field).performImeAction()
        compose.waitUntil(5_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
    }

    /** Held, OK does not open the page first, nor chooses anything as it is let go. */
    @Test
    fun aLongOkOpensTheMenuOfTheMovie() {
        show()
        goTo("Alpha")
        assertTrue(exists("OK : ouvrir · OK long : menu · Droite : chaînes · Retour : onglets"))
        holdOk()
        assertTrue(isMenuShown())
        assertTrue(exists("OK : choisir · Gauche ou Retour : fermer"))
        assertTrue("told", spoken().any { "Ajouter aux favoris" in it })
        assertEquals(listOf("Ajouter aux favoris", "Ajouter à une playlist…"), entries())
        assertEquals(emptyList<String>(), led)
        assertEquals(emptyList<String>(), ofMovies.written)
    }

    @Test
    fun aShortOkStillOpensThePage() {
        show()
        goTo("Alpha")
        press(Key.DirectionCenter)
        assertFalse(isMenuShown())
        assertEquals(listOf("movie Alpha"), led)
    }

    @Test
    fun theMenuIsClosedByBackAndByTheArrowOnTheSameLine() {
        show()
        goTo("Alphabet")
        holdOk()
        back()
        assertFalse(isMenuShown())
        assertEquals("Alphabet", selected())
        holdOk()
        assertTrue(isMenuShown())
        press(Key.DirectionLeft)
        assertFalse(isMenuShown())
        assertEquals("Alphabet", selected())
        press(Key.DirectionCenter)
        assertEquals("a short OK is again for the page", listOf("movie Alphabet"), led)
    }

    /** The arrow held down closes the menu, and does nothing more to what was found. */
    @Test
    fun theArrowThatClosesTheMenuHeldDownGoesNoFurther() {
        show()
        goTo("Alphabet")
        holdOk()
        press(Key.DirectionLeft, millis = 1_500)
        assertFalse(isMenuShown())
        assertEquals("Alphabet", selected())
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun fromRightToLeftTheOtherArrowClosesIt() {
        show(direction = LayoutDirection.Rtl)
        goTo("Alpha")
        holdOk()
        press(Key.DirectionLeft)
        assertTrue(isMenuShown())
        press(Key.DirectionRight)
        assertFalse(isMenuShown())
        assertEquals("Alpha", selected())
    }

    @Test
    fun aMovieGoesAmongTheFavouritesAndOutOfThem() {
        show()
        goTo("Alpha")
        holdOk()
        choose("Ajouter aux favoris")
        assertEquals(listOf("favourite Alpha true"), ofMovies.written)
        assertTrue(exists("Ajouté aux favoris : Alpha"))
        assertEquals("Alpha", selected())
        holdOk()
        choose("Retirer des favoris")
        assertEquals(listOf("favourite Alpha true", "favourite Alpha false"), ofMovies.written)
        assertEquals("the remote stays on it", "Alpha", selected())
        assertEquals(emptyList<String>(), ofSeries.written)
    }

    @Test
    fun aMovieGoesToAPlaylist() {
        show()
        goTo("Alpha")
        holdOk()
        choose("Ajouter à une playlist…")
        assertTrue(isMenuShown())
        assertTrue(exists("Ajouter « Alpha » à…"))
        assertTrue(exists("1 film"))
        choose("Hiver")
        assertFalse(isMenuShown())
        assertEquals(listOf("add 1 Alpha"), ofMovies.written)
        assertEquals("Alpha", selected())
        holdOk()
        choose("Ajouter à une playlist…")
        assertTrue(exists("déjà dedans"))
        choose("Hiver")
        assertTrue(exists("Déjà dans « Hiver » : Alpha"))
        assertEquals("it is there already", listOf("add 1 Alpha"), ofMovies.written)
    }

    @Test
    fun aMovieGoesToANewPlaylist() {
        show()
        goTo("Alpha")
        holdOk()
        choose("Ajouter à une playlist…")
        choose("Nouvelle playlist")
        name("Été")
        assertEquals(listOf("make Été Alpha"), ofMovies.written)
        assertEquals("Alpha", selected())
        press(Key.DirectionCenter)
        assertEquals(listOf("movie Alpha"), led)
    }

    /** Counted as series are. */
    @Test
    fun aSeriesGoesToTheListsOfTheSeries() {
        show()
        goTo("Alpha la série", inTab = 1)
        holdOk()
        assertEquals("Ajouter aux favoris", textOf(MENU_CURSOR_TAG))
        choose("Ajouter à une playlist…")
        assertTrue(exists("Du dimanche"))
        assertFalse(exists("Hiver"))
        assertTrue(exists("déjà dedans"))
        assertTrue(exists("2 séries"))
        back()
        holdOk()
        choose("Ajouter aux favoris")
        assertEquals(listOf("favourite Alpha la série true"), ofSeries.written)
        assertEquals(emptyList<String>(), ofMovies.written)
        press(Key.DirectionCenter)
        assertEquals(listOf("series Alpha la série"), led)
    }

    /** Refused for its PIN, which the search does not ask for: said as the wall says it. */
    @Test
    fun aPlaylistThatRefusesTheMovieIsSaidAndTheRemoteStays() {
        show()
        goTo("Alpha")
        ofMovies.end = GestureEnd.Locked
        holdOk()
        choose("Ajouter à une playlist…")
        choose("Hiver")
        assertTrue(exists("La modification n’a pas pu être enregistrée."))
        assertEquals("[Alphonse], Soirée[Alphabet], Hiver[]", ofMovies.told)
        assertEquals("Alpha", selected())
    }

    @Test
    fun aProfileWithoutListsHasNoMenu() {
        show(movies = FakeMovieSearch(listOf("Alpha")), series = FakeMovieSearch(null))
        goTo("Alpha")
        assertFalse(exists("OK long"))
        holdOk()
        assertFalse(isMenuShown())
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionCenter)
        assertEquals(listOf("movie Alpha"), led)
    }

    /** What offers to read the movies is none of them. */
    @Test
    fun aCatalogueNeverReadHasNoMenu() {
        show(movies = FakeMovieSearch(null, ofMovies), series = FakeMovieSearch(null, ofSeries))
        press(Key.DirectionDown, Key.DirectionDown)
        assertFalse(exists("OK long"))
        holdOk()
        assertFalse(isMenuShown())
        press(Key.DirectionCenter)
        assertEquals(listOf("movies"), led)
    }

    /** The menu stays that of the movie it was opened on; the remote is on its neighbour once it is closed. */
    @Test
    fun aMovieThatGoesUnderItsMenuIsStillTheOneKept() {
        show()
        goTo("Alphabet")
        holdOk()
        movies.names = listOf("Alpha", "Alphonse")
        lists = listsOf(samples.take(1))
        rest()
        assertTrue(isMenuShown())
        assertTrue("its name", exists("Alphabet"))
        choose("Ajouter aux favoris")
        assertEquals(listOf("favourite Alphabet true"), ofMovies.written)
        assertEquals("Alphonse", selected())
        assertEquals(emptyList<String>(), led)
    }

    /** As a screen reader does it, on a line the remote is not on. */
    @Test
    fun aScreenReaderOpensTheMenuOfALine() {
        show()
        goTo("Alpha")
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick) and hasText("Alphonse")).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertTrue(isMenuShown())
        choose("Retirer des favoris")
        assertEquals(listOf("favourite Alphonse false"), ofMovies.written)
        assertEquals("Alphonse", selected())
    }

    /** The channel that plays on keeps its picture in sight. */
    @Test
    fun theMenuIsUnderThePictureOfTheChannel() {
        show(inset = GUIDE_INSET)
        goTo("Alpha")
        holdOk()
        assertTrue(compose.onNodeWithTag(MENU_TAG).fetchSemanticsNode().boundsInRoot.top >= GUIDE_INSET.bottom.value)
    }

    /** The menu of a channel is its own. */
    @Test
    fun aChannelKeepsItsMenu() {
        show(organizer = ListOrganizer(MenuAction.entries.toSet(), flowOf(emptyList())) { CompletableDeferred(GestureEnd.Done) })
        goTo("Alpha")
        press(Key.DirectionRight)
        assertEquals("Alpha Info", compose.onNodeWithTag(LIST_CURSOR_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].last().text)
        assertTrue(exists("OK : regarder · OK long : menu"))
        holdOk()
        assertTrue(isMenuShown())
        assertTrue("what a channel alone has", "Renommer" in entries())
        assertEquals(emptyList<String>(), led)
        back()
        press(Key.DirectionCenter)
        assertEquals(listOf("play 1"), led)
    }
}
