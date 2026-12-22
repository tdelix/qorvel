package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.movies.CatalogueState
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.tv.movies.MoviesLoad
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.movies.MoviesScreen
import io.github.zimbrel.qorvel.tv.movies.MoviesSource
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test

/** The screen of the movies in each of its states, over a catalogue of fictive movies. */
@OptIn(ExperimentalTestApi::class)
class MoviesScreenshotTest : ScreenshotTest() {

    private val categories = listOf(MovieCategory("1", "Action"), MovieCategory("2", "Drame"), MovieCategory("3", "Comédie"))
    private val movies = listOf(
        MovieEntry("11", "Alpha, la suite", "1", "mkv"),
        MovieEntry("12", "Beta", "1", "mp4"),
        MovieEntry("13", "Le long voyage de Gamma au bout de la nuit et du monde entier", "1", "mkv"),
    )

    private fun source(catalogue: CatalogueState = CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED), shown: List<MovieCategory> = categories) = MoviesSource(
        catalogue = flowOf(catalogue),
        categories = { shown },
        inCategory = { key, _ -> flowOf(MoviePage(movies.filter { it.categoryKey == key }, isWhole = true)) },
        search = { text -> movies.filter { it.name.contains(text, ignoreCase = true) } },
        resumeOf = { if (it.key == "12") MovieResume(5_025_000, 7_200_000, 1L) else null },
        player = MoviePlayerSource(
            engine = { FakePlaybackEngine() },
            itemOf = { _, _ -> error("no stream here") },
            keep = { _, _, _ -> },
            forget = {},
            resumeOf = { null },
            trackLanguages = emptyFlow(),
        ),
    )

    @Composable
    private fun Movies(source: MoviesSource, language: String = "fr", isUnderTheRail: Boolean = false) = InterfaceLanguage(language) {
        AppScreen {
            MoviesScreen(source, RenderLevel.STANDARD, remember { MoviesPlace() }, onTop = {}, hasRemote = !isUnderTheRail, onPlay = { _, _ -> })
            if (isUnderTheRail) MainRail(RailEntry.MOVIES, "Léa", RenderLevel.STANDARD, onOpen = {}, onScreen = {}, onQuit = {})
        }
    }

    private fun press(key: Key) {
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(key) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
    }

    private fun press(first: Key, second: Key) {
        press(first)
        press(second)
    }

    private fun loaded() {
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Drame")).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun theList() {
        loaded()
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Beta")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun theCard() {
        theList()
        press(Key.DirectionDown, Key.DirectionCenter)
    }

    @Test
    fun loading() = screenshot("movies-loading", then = { compose.mainClock.advanceTimeBy(500) }) { Movies(source(CatalogueState(MoviesHeld.Nothing, end = null))) }

    @Test
    fun failed() = screenshot("movies-failed") { Movies(source(CatalogueState(MoviesHeld.Nothing, MoviesLoad.FAILED))) }

    @Test
    fun withoutMovies() = screenshot("movies-unsupported") { Movies(source(CatalogueState(MoviesHeld.Nothing, MoviesLoad.UNSUPPORTED))) }

    @Test
    fun noCategory() = screenshot("movies-empty") { Movies(source(shown = emptyList())) }

    @Test
    fun categories() = screenshot("movies-categories", then = ::loaded) { Movies(source()) }

    /** Of a first read: the categories before the movies, then what is there of them. */
    @Test
    fun filling() {
        val filling = CatalogueState(MoviesHeld.Part, end = null)
        screenshot("movies-filling", then = ::loaded) { Movies(source(filling)) }
        screenshot("movies-filling-empty", then = { loaded(); press(Key.DirectionDown) }) { Movies(source(filling)) }
    }

    @Test
    fun cut() = screenshot("movies-cut", then = ::loaded) { Movies(source(CatalogueState(MoviesHeld.Part, MoviesLoad.FAILED))) }

    @Test
    fun categoriesInEachLanguage() = TRANSLATED_LANGUAGES.filter { it != "fr" }.forEach { language ->
        screenshot("movies-categories-$language", then = ::loaded) { Movies(source(CatalogueState(MoviesHeld.Part, MoviesLoad.FAILED)), language) }
    }

    @Test
    fun largerTextsBesideTheCategories() = screenshot("movies-categories-large", then = ::loaded) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(CatalogueState(MoviesHeld.Part, MoviesLoad.FAILED))) }
    }

    @Test
    fun underTheRail() = screenshot("rail-over-movies", then = ::loaded) { Movies(source(), isUnderTheRail = true) }

    @Test
    fun theMoviesOfACategory() = screenshot("movies-list", then = ::theList) { Movies(source()) }

    @Test
    fun aMovieWithAResume() = screenshot("movies-card-resume", then = ::theCard) { Movies(source()) }

    @Test
    fun aMovieWithoutAResume() = screenshot("movies-card", then = { theList(); press(Key.DirectionCenter) }) { Movies(source()) }

    @Test
    fun cardInEachLanguage() = TRANSLATED_LANGUAGES.filter { it != "fr" }.forEach { language ->
        screenshot("movies-card-resume-$language", then = {
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Drame")).fetchSemanticsNodes().isNotEmpty() }
            press(Key.DirectionCenter)
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Beta")).fetchSemanticsNodes().isNotEmpty() }
            press(Key.DirectionDown, Key.DirectionCenter)
        }) { Movies(source(), language) }
    }

    @Test
    fun largerTexts() = screenshot("movies-large", then = ::theCard) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source()) }
    }
}
