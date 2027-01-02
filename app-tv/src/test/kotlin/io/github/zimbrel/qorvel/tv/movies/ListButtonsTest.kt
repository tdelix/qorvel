package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.screenshot.TextScales
import io.github.zimbrel.qorvel.tv.series.FoundSeriesHost
import io.github.zimbrel.qorvel.tv.series.SERIES_LIST_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_LOADING_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_PLAY_TAG
import io.github.zimbrel.qorvel.tv.series.SampleSeries
import io.github.zimbrel.qorvel.tv.series.SeriesHost
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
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
import org.robolectric.annotation.GraphicsMode

private const val READ_ON = "Haut et bas : lire la suite"
private const val READ_ON_IN_GERMAN = "Oben und unten: weiterlesen"
private const val LEAVES_IN_GERMAN = "OK: zu den Schaltflächen"

/** What the page of a movie or of a series does with the lists of the profile, opened from the wall or from the search. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class ListButtonsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val alpha = MovieEntry("11", "Alpha", "1", "mkv")
    private val longNamed = MovieEntry("13", "Les chroniques de la vallée perdue et de ses gardiens", "1", "mkv")
    private val beta = MovieEntry("12", "Beta", "1", "mp4")
    private var stopped: MovieResume? = null
    private val summary = (1..160).joinToString(" ") { "mot$it" } + " dernier."
    private val lists = SampleOwnLists(emptyList(), "Soirée" to listOf(beta), "Hiver" to emptyList())
    private val series = SampleSeries(MoviePosters({ FakeLogoLoader() }, { null })).apply { summaries = mapOf("11" to summary) }
    private val told = mutableListOf<String>()
    private lateinit var activity: ActivityController<ComponentActivity>

    private fun movies(lists: OwnLists? = this.lists) = MoviesSource(
        catalogue = flowOf(CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)),
        categories = { listOf(MovieCategory("1", "Action")) },
        inCategory = { _, _ -> flowOf(MoviePage(listOf(alpha, beta), isWhole = true)) },
        begun = flowOf(emptyList()),
        resumeOf = { stopped },
        posters = MoviePosters({ FakeLogoLoader() }, { null }),
        detailsOf = { MovieDetails(summary, 112.minutes, 2019) },
        player = MoviePlayerSource({ FakePlaybackEngine() }, { _, _ -> error("no stream here") }, { _, _, _ -> }, {}, { null }, emptyFlow()),
        lists = lists,
    )

    private fun show(fontScale: Float = 1f, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr, screen: @Composable () -> Unit) {
        // The width of a text would depend on the tests run before.
        TextScales.forget()
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale), LocalLayoutDirection provides direction) { screen() }
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    private fun showFound(lists: OwnLists? = this.lists, inset: LiveInset? = null, fontScale: Float = 1f, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr, movie: MovieEntry = alpha) {
        val source = movies(lists)
        show(fontScale, language, direction) {
            FoundMovieHost(source, ShelvedMovie(movie, "Action"), RenderLevel.STANDARD, onBack = { told += "back" }, onStart = { told += "start" }, onPlaying = {}, inset = inset)
        }
        awaitOn(if (stopped == null) MOVIES_PLAY_TAG else MOVIES_RESUME_TAG)
    }

    private fun showFoundSeries() {
        series.lists = lists
        val source = series.source()
        show { FoundSeriesHost(source, ShelvedMovie(series.alpha, "Drames"), RenderLevel.STANDARD, onBack = { told += "back" }, onPlaying = { if (it) told += "playing" }) }
    }

    private fun press(vararg keys: Any, millis: Long = 50) = keys.forEach { key ->
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(key as Key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun exists(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitOn(tag: String) = compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(tag), 5_000)

    private fun textOf(tag: String) = compose.onNode(hasTestTag(tag)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().first().text

    private fun boundsOf(tag: String): Rect = compose.onNode(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun choose(entry: String) {
        compose.waitUntilExactlyOneExists(hasTestTag(MENU_TAG), 5_000)
        repeat(6) { if (textOf(MENU_CURSOR_TAG) != entry) press(Key.DirectionDown) }
        assertEquals(entry, textOf(MENU_CURSOR_TAG))
        press(Key.DirectionCenter)
    }

    /** The page of Alpha from the wall. */
    private fun openFromTheWall() {
        val source = movies()
        show { MoviesScreen(source, RenderLevel.STANDARD, remember { MoviesPlace() }, onTop = {}, onPlay = { movie, from -> told += "play ${movie.name} from $from" }) }
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Action"), 5_000)
        press(Key.DirectionRight)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Alpha"), 5_000)
        press(Key.DirectionCenter)
        awaitOn(if (stopped == null) MOVIES_PLAY_TAG else MOVIES_RESUME_TAG)
    }

    @Test
    fun theMovieIsPutAmongTheFavouritesAndTakenOut() {
        showFound()
        press(Key.DirectionDown)
        awaitOn(CARD_FAVOURITE_TAG)
        assertEquals("Ajouter aux favoris", textOf(CARD_FAVOURITE_TAG))
        assertTrue(exists("OK : choisir · Retour : revenir"))
        val before = boundsOf(CARD_PLAYLIST_TAG)
        press(Key.DirectionCenter)
        assertEquals("Retirer des favoris", textOf(CARD_FAVOURITE_TAG))
        assertTrue(exists("Ajouté aux favoris : Alpha"))
        assertEquals("the one beside it stays where it is", before, boundsOf(CARD_PLAYLIST_TAG))
        awaitOn(CARD_FAVOURITE_TAG)
        press(Key.DirectionCenter)
        assertEquals("Ajouter aux favoris", textOf(CARD_FAVOURITE_TAG))
        assertEquals(listOf("favourite Alpha true", "favourite Alpha false"), lists.written)
        assertEquals(emptyList<String>(), told)
    }

    /** Play is still the first, with the remote, and nothing is between it and OK. */
    @Test
    fun theFirstButtonStillPlays() {
        showFound()
        assertTrue(boundsOf(MOVIES_PLAY_TAG).bottom < boundsOf(CARD_FAVOURITE_TAG).top)
        press(Key.DirectionCenter)
        assertEquals(listOf("start"), told)
    }

    @Test
    fun theFirstButtonStillGoesOnWhereTheMovieStopped() {
        stopped = MovieResume(5_025_000, 7_200_000, 1L)
        openFromTheWall()
        assertTrue(boundsOf(MOVIES_RESUME_TAG).bottom < boundsOf(CARD_FAVOURITE_TAG).top)
        press(Key.DirectionCenter)
        assertEquals(listOf("play Alpha from 5025000"), told)
    }

    @Test
    fun theFirstButtonStillPlaysASeries() {
        showFoundSeries()
        awaitOn(SERIES_PLAY_TAG)
        assertTrue(boundsOf(SERIES_PLAY_TAG).bottom < boundsOf(CARD_FAVOURITE_TAG).top)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { told.isNotEmpty() }
        assertEquals(listOf("playing"), told)
    }

    @Test
    fun theMovieGoesToAPlaylistAndTheRemoteStaysOnTheButton() {
        showFound()
        press(Key.DirectionDown, Key.DirectionRight)
        awaitOn(CARD_PLAYLIST_TAG)
        press(Key.DirectionCenter)
        assertTrue(exists("Ajouter « Alpha » à…"))
        assertTrue(exists("OK : choisir · Gauche ou Retour : fermer"))
        choose("Hiver")
        assertFalse(has(MENU_TAG))
        assertEquals(listOf("add 1 Alpha"), lists.written)
        awaitOn(CARD_PLAYLIST_TAG)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun theMovieGoesToANewPlaylist() {
        showFound()
        press(Key.DirectionDown, Key.DirectionRight, Key.DirectionCenter)
        choose("Nouvelle playlist")
        val field = hasSetTextAction() and hasAnyAncestor(isDialog())
        compose.waitUntilExactlyOneExists(field, 5_000)
        compose.onNode(field).performTextReplacement("Été")
        compose.onNode(field).performImeAction()
        compose.waitUntil(5_000) { lists.written == listOf("make Été Alpha") }
        awaitOn(CARD_PLAYLIST_TAG)
    }

    /** Back and the arrow close the menu first, then the page; held down, the arrow does not go from one to the other. */
    @Test
    fun theMenuIsClosedBeforeThePage() {
        showFound()
        press(Key.DirectionDown, Key.DirectionRight, Key.DirectionCenter)
        assertTrue(has(MENU_TAG))
        back()
        assertFalse(has(MENU_TAG))
        press(Key.DirectionCenter)
        press(Key.DirectionLeft, millis = 1_500)
        assertFalse(has(MENU_TAG))
        awaitOn(CARD_PLAYLIST_TAG)
        assertEquals(emptyList<String>(), told)
        press(Key.DirectionLeft)
        awaitOn(CARD_FAVOURITE_TAG)
        assertEquals("the arrow goes to the button before first", emptyList<String>(), told)
        press(Key.DirectionLeft)
        assertEquals(listOf("back"), told)
        back()
        assertEquals(listOf("back", "back"), told)
    }

    @Test
    fun fromRightToLeftTheArrowsAreTheOtherWayRound() {
        showFound(direction = LayoutDirection.Rtl)
        press(Key.DirectionDown, Key.DirectionLeft)
        awaitOn(CARD_PLAYLIST_TAG)
        press(Key.DirectionRight)
        awaitOn(CARD_FAVOURITE_TAG)
        assertEquals(emptyList<String>(), told)
    }

    /** Side by side where they are whole: Down reads the summary from either. */
    @Test
    fun theSummaryIsReadFromTheLastButton() {
        stopped = MovieResume(5_025_000, 7_200_000, 1L)
        showFound()
        compose.waitUntil(5_000) { has(MOVIES_SUMMARY_TAG) }
        assertEquals(boundsOf(CARD_FAVOURITE_TAG).top, boundsOf(CARD_PLAYLIST_TAG).top)
        press(Key.DirectionDown, Key.DirectionDown)
        awaitOn(CARD_FAVOURITE_TAG)
        assertTrue(exists(READ_ON))
        press(Key.DirectionRight, Key.DirectionCenter)
        assertTrue(exists("OK : choisir · Gauche ou Retour : fermer"))
        assertFalse("the arrows are those of the menu", exists(READ_ON))
        back()
        press(Key.DirectionDown)
        assertTrue(exists("OK : revenir aux boutons"))
        press(Key.DirectionCenter)
        awaitOn(MOVIES_RESUME_TAG)
    }

    /** One under the other, the last one alone reads the summary. */
    @Test
    fun theSummaryIsReadFromTheLastButtonOfThoseOneUnderTheOther() {
        stopped = MovieResume(5_025_000, 7_200_000, 1L)
        showFound(inset = GUIDE_INSET, fontScale = 2f, language = "de")
        compose.waitUntil(5_000) { has(MOVIES_SUMMARY_TAG) }
        assertTrue(boundsOf(CARD_FAVOURITE_TAG).bottom < boundsOf(CARD_PLAYLIST_TAG).top)
        press(Key.DirectionDown, Key.DirectionDown)
        awaitOn(CARD_FAVOURITE_TAG)
        press(Key.DirectionDown)
        awaitOn(CARD_PLAYLIST_TAG)
        press(Key.DirectionDown)
        assertTrue(exists(LEAVES_IN_GERMAN))
        press(Key.DirectionCenter)
        awaitOn(MOVIES_RESUME_TAG)
    }

    /** Under a title so long that not a line of it shows, the summary is not said to be read on, and does not take the remote. */
    @Test
    fun aSummaryWithoutALineToShowIsNotRead() {
        stopped = MovieResume(5_025_000, 7_200_000, 1L)
        showFound(inset = GUIDE_INSET, fontScale = 2f, language = "de", movie = MovieEntry("14", "Les chroniques de la vallée perdue et de ses gardiens, ou comment ils avaient tous promis de ne jamais y revenir un jour", "1", "mkv"))
        compose.waitUntil(5_000) { has(MOVIES_FACTS_TAG) }
        press(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown)
        awaitOn(CARD_PLAYLIST_TAG)
        assertFalse(exists(READ_ON_IN_GERMAN))
        press(Key.DirectionDown)
        awaitOn(CARD_PLAYLIST_TAG)
        for (tag in listOf(CARD_FAVOURITE_TAG, CARD_PLAYLIST_TAG)) assertEquals(44f, boundsOf(tag).height, 0.5f)
    }

    /**
     * With a title on two lines and a long summary, in the largest texts and in each language, beside a channel or not, each button is whole on the
     * screen above the summary, of which a line at least shows.
     */
    @Test
    fun theButtonsStayWholeInTheLargestTexts() {
        stopped = MovieResume(5_025_000, 7_200_000, 1L)
        for (language in TRANSLATED_LANGUAGES) for (inset in listOf(null, GUIDE_INSET)) {
            showFound(inset = inset, fontScale = 2f, language = language, movie = longNamed)
            compose.waitUntil(5_000) { has(MOVIES_SUMMARY_TAG) }
            val end = if (inset == null) 960f else 600f
            val help = boundsOf(MOVIES_CARD_HELP_TAG).top
            for (tag in listOf(CARD_FAVOURITE_TAG, CARD_PLAYLIST_TAG)) {
                val its = boundsOf(tag)
                val where = "$tag in $language, ${if (inset == null) "alone" else "beside a channel"}: $its"
                assertEquals(where, 44f, its.height, 0.5f)
                assertTrue(where, its.right <= end && its.bottom <= help && its.bottom <= boundsOf(MOVIES_FACTS_TAG).top)
            }
            val seen = boundsOf(MOVIES_SUMMARY_TAG)
            assertTrue("a line of the summary in $language: $seen", seen.height >= 19f && seen.bottom <= help)
            activity.pause().stop().destroy()
        }
    }

    /** As before: what is under the first buttons is read at once. */
    @Test
    fun aProfileWithoutListsHasNoSuchButton() {
        showFound(lists = null)
        compose.waitUntil(5_000) { has(MOVIES_SUMMARY_TAG) }
        assertFalse(has(CARD_FAVOURITE_TAG) || has(CARD_PLAYLIST_TAG))
        press(Key.DirectionDown)
        assertTrue(exists("OK : revenir aux boutons"))
    }

    @Test
    fun fromTheWallTheButtonsAreThereToo() {
        openFromTheWall()
        press(Key.DirectionDown, Key.DirectionCenter)
        assertEquals(listOf("favourite Alpha true"), lists.written)
        press(Key.DirectionRight, Key.DirectionCenter)
        choose("Soirée")
        assertEquals(listOf("favourite Alpha true", "add 0 Alpha"), lists.written)
        press(Key.DirectionUp)
        awaitOn(MOVIES_PLAY_TAG)
        back()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Alpha"), 5_000)
    }

    /** From the favourites, the page of the only one of them: taken out and put back, it is where the page leads back. */
    @Test
    fun theOnlyFavouriteTakenOutAndPutBackFromItsPageKeepsTheRemote() {
        lists.all.value = lists.all.value.map { if (it.line == OwnLine.Favourites) it.copy(titles = listOf(alpha)) else it }
        val source = movies()
        show { MoviesScreen(source, RenderLevel.STANDARD, remember { MoviesPlace() }, onTop = {}, onPlay = { _, _ -> }) }
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Favoris"), 5_000)
        press(Key.DirectionRight)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Alpha"), 5_000)
        press(Key.DirectionCenter)
        awaitOn(MOVIES_PLAY_TAG)
        press(Key.DirectionDown, Key.DirectionCenter)
        assertEquals("Ajouter aux favoris", textOf(CARD_FAVOURITE_TAG))
        press(Key.DirectionCenter)
        assertEquals("Retirer des favoris", textOf(CARD_FAVOURITE_TAG))
        back()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Alpha"), 5_000)
        press(Key.DirectionCenter)
        awaitOn(MOVIES_PLAY_TAG)
        press(Key.DirectionDown, Key.DirectionCenter)
        back()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Favoris"), 5_000)
    }

    @Test
    fun aSeriesThatWasFoundGoesToTheListsOfTheSeries() {
        showFoundSeries()
        awaitOn(SERIES_PLAY_TAG)
        press(Key.DirectionDown)
        awaitOn(SERIES_LIST_TAG)
        press(Key.DirectionDown)
        awaitOn(CARD_FAVOURITE_TAG)
        press(Key.DirectionCenter)
        assertEquals(listOf("favourite FR - Alpha true"), lists.written)
        press(Key.DirectionRight, Key.DirectionCenter)
        assertTrue("counted as series", exists("1 série"))
        assertFalse("the arrows are those of the menu", exists(READ_ON))
        choose("Hiver")
        assertEquals(listOf("favourite FR - Alpha true", "add 1 FR - Alpha"), lists.written)
        awaitOn(CARD_PLAYLIST_TAG)
        press(Key.DirectionDown)
        assertTrue(exists("OK : revenir aux boutons"))
        back()
        assertEquals(listOf("back"), told)
    }

    /** The episodes that come take the remote only from what was in their place. */
    @Test
    fun theEpisodesThatComeLeaveTheRemoteOnTheLists() {
        val known = MutableStateFlow(SeriesEpisodes.Known(null, isReading = true))
        series.answers.add(known)
        showFoundSeries()
        awaitOn(SERIES_LOADING_TAG)
        press(Key.DirectionDown)
        awaitOn(CARD_FAVOURITE_TAG)
        val before = boundsOf(CARD_FAVOURITE_TAG)
        known.value = SeriesEpisodes.Known(series.episodes, isReading = false)
        compose.waitUntil(5_000) { has(SERIES_PLAY_TAG) }
        awaitOn(CARD_FAVOURITE_TAG)
        assertEquals("nothing moves for them", before, boundsOf(CARD_FAVOURITE_TAG))
        press(Key.DirectionUp)
        awaitOn(SERIES_LIST_TAG)
    }

    @Test
    fun theEpisodesThatComeStillTakeTheRemoteFromTheirPlace() {
        val known = MutableStateFlow(SeriesEpisodes.Known(null, isReading = true))
        series.answers.add(known)
        showFoundSeries()
        awaitOn(SERIES_LOADING_TAG)
        known.value = SeriesEpisodes.Known(series.episodes, isReading = false)
        awaitOn(SERIES_PLAY_TAG)
    }

    @Test
    fun theCardOfASeriesFromTheWallHasThemToo() {
        series.lists = lists
        val source = series.source()
        show { SeriesHost(source, RenderLevel.STANDARD, remember { MoviesPlace() }, onTop = {}, onPlaying = {}) }
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Drames"), 5_000)
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Alpha"), 5_000)
        press(Key.DirectionCenter)
        awaitOn(SERIES_PLAY_TAG)
        press(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter)
        assertEquals(listOf("favourite FR - Alpha true"), lists.written)
    }
}
