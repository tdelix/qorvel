package io.github.zimbrel.qorvel.tv.screenshot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.movies.CatalogueState
import io.github.zimbrel.qorvel.tv.movies.CatalogueWords
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.FoundMovieHost
import io.github.zimbrel.qorvel.tv.movies.LocalCatalogueWords
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerScreen
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.tv.movies.MovieSign
import io.github.zimbrel.qorvel.tv.movies.MoviesLoad
import io.github.zimbrel.qorvel.tv.movies.MOVIES_HELP_TAG
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.movies.MoviesScreen
import io.github.zimbrel.qorvel.tv.movies.MoviesSource
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.movies.OwnList
import io.github.zimbrel.qorvel.tv.movies.OwnLists
import io.github.zimbrel.qorvel.tv.movies.SampleOwnLists
import io.github.zimbrel.qorvel.tv.movies.SampleSorting
import io.github.zimbrel.qorvel.tv.movies.ShelvedMovie
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.SoundFormat
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.TrackSound
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.freeAccent
import io.github.zimbrel.qorvel.ui.movies.LocalDeviceClock
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog

/** The screen of the movies in each of its states, over a catalogue of fictive movies. */
@OptIn(ExperimentalTestApi::class)
class MoviesScreenshotTest : ScreenshotTest() {

    private val categories = listOf(MovieCategory("1", "Action"), MovieCategory("2", "Drame"), MovieCategory("3", "Comédie"))
    private val movies = listOf(
        MovieEntry("11", "|FR| Alpha, la suite", "1", "mkv"),
        MovieEntry("12", "Beta", "1", "mp4"),
        MovieEntry("13", "FR - Le long voyage de Gamma au bout de la nuit et du monde entier", "1", "mkv"),
    ) + listOf("Delta", "Epsilon", "Zeta au loin", "Eta", "Thêta", "Iota", "Kappa et les siens", "Lambda", "Mu").mapIndexed { at, name -> MovieEntry("${14 + at}", name, "1", "mkv") }

    /** One is short, one is longer than its room; nothing is told of the others. */
    private val details = mapOf(
        "11" to MovieDetails("Deux sœurs retrouvent la maison de leur enfance, et une porte qu’elles n’avaient jamais vue.", 112.minutes, 2019),
        "12" to MovieDetails(LONG_SUMMARY, 120.minutes, 1987),
        "13" to MovieDetails(LONG_SUMMARY, 47.minutes, 2024),
    )

    /** Of the first page: one has none, one is not made as a poster, one is still on its way. */
    private val posters = object : LogoLoader {
        override fun cached(logo: Logo, px: Int): ImageBitmap? = null

        override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = when (val key = logo.address.substringAfterLast('/').toInt()) {
            16 -> awaitCancellation()
            18 -> picture(key, 300, 200)
            else -> picture(key, 200, 300)
        }
    }

    private fun picture(seed: Int, width: Int, height: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.HSVToColor(floatArrayOf(seed * 47f % 360, 0.55f, 0.55f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(floatArrayOf((seed * 47f + 160) % 360, 0.45f, 0.85f)) }
        canvas.drawCircle(width * 0.5f, height * 0.4f, width * 0.25f, paint)
        return bitmap.asImageBitmap()
    }

    private fun source(catalogue: CatalogueState = CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED), shown: List<MovieCategory> = categories, begun: List<BegunMovie> = emptyList(), gone: MutableSet<String> = mutableSetOf(), lists: OwnLists? = null, sorts: SampleSorting? = null) = MoviesSource(
        catalogue = flowOf(catalogue),
        categories = { shown.filter { it.key !in gone } },
        inCategory = { key, _ -> movies.filter { it.categoryKey == key }.let { its -> sorts?.pages(its) ?: flowOf(MoviePage(its, isWhole = true)) } },
        sorting = sorts?.sorting,
        begun = flowOf(begun),
        resumeOf = { if (it.key == "12") MovieResume(5_025_000, 7_200_000, 1L) else null },
        posters = MoviePosters({ posters }) { movie -> Logo.of("http://poster.invalid/${movie.key}").takeIf { movie.key != "14" } },
        detailsOf = { details[it.key] },
        toldOf = { details[it.key] },
        player = MoviePlayerSource(
            engine = { FakePlaybackEngine() },
            itemOf = { _, _ -> error("no stream here") },
            keep = { _, _, _ -> },
            seen = {},
            resumeOf = { null },
            trackLanguages = emptyFlow(),
        ),
        leaveBegun = { { true } },
        lists = lists,
        organizer = object : CategoryOrganizer {
            override suspend fun hidesSome() = gone.isNotEmpty()
            override suspend fun hide(names: Map<String, String>) = GestureEnd.Done.also { gone += names.keys }
            override suspend fun show(keys: Set<String>) = GestureEnd.Done.also { gone -= keys }
            override suspend fun move(key: String, after: String?, before: String?) = GestureEnd.Done
        },
    )

    @Composable
    private fun Movies(source: MoviesSource, language: String = "fr", isUnderTheRail: Boolean = false, level: RenderLevel = RenderLevel.STANDARD, colors: ChosenColors = ChosenColors(), margin: Int = 0, direction: LayoutDirection? = null) = InterfaceLanguage(language) {
        // Within the language, which has its own.
        CompositionLocalProvider(LocalLayoutDirection provides (direction ?: LocalLayoutDirection.current)) { AppScreen(colors, margin) {
            MoviesScreen(source, level, remember { MoviesPlace() }, onTop = {}, hasRemote = !isUnderTheRail, onPlay = { _, _ -> })
            if (isUnderTheRail) MainRail(RailEntry.MOVIES, "Léa", RenderLevel.STANDARD, onOpen = {}, onScreen = {}, onQuit = {}, isInBand = true)
        } }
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

    /** Past those begun, which its wall tells by their line. */
    private fun theListAfterThoseBegun() {
        loaded()
        press(Key.DirectionDown, Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Delta")).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun theCard() {
        theList()
        press(Key.DirectionRight, Key.DirectionCenter)
    }

    @Test
    fun loading() = screenshot("movies-loading", then = { compose.mainClock.advanceTimeBy(500) }) { Movies(source(CatalogueState(MoviesHeld.Nothing, end = null))) }

    @Test
    fun failed() = screenshot("movies-failed") { Movies(source(CatalogueState(MoviesHeld.Nothing, MoviesLoad.FAILED))) }

    /** The longest of what is said at the bottom. */
    @Test
    fun failedInLargeTexts() = screenshot("movies-failed-large") {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            Movies(source(CatalogueState(MoviesHeld.Nothing, MoviesLoad.FAILED)), "de")
        }
    }

    @Test
    fun failedFromRightToLeft() = screenshot("movies-failed-rtl") {
        Movies(source(CatalogueState(MoviesHeld.Nothing, MoviesLoad.FAILED)), direction = LayoutDirection.Rtl)
    }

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

    private val longNames = listOf("Documentaires animaliers et grands voyages", "Science-fiction et fantastique", "Drame", "Dessins animés", "Dokumentarfilmwissenschaftsgeschichte heute")
        .mapIndexed { index, name -> MovieCategory("${index + 1}", name) }

    /** A name longer than its line goes on the next one, a word longer than that ends with a sign, and the name is whole above the wall. */
    @Test
    fun longNamesOfCategories() {
        screenshot("movies-categories-long", then = ::loaded) { Movies(source(shown = longNames)) }
        screenshot("movies-categories-long-rtl", then = ::loaded) { Movies(source(shown = longNames), direction = LayoutDirection.Rtl) }
        screenshot("movies-categories-long-large", then = ::loaded) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(shown = longNames)) }
        }
    }

    @Test
    fun underTheRail() = screenshot("rail-over-movies", then = ::loaded) { Movies(source(), isUnderTheRail = true) }

    @Test
    fun theMoviesOfACategory() = screenshot("movies-list", then = ::theList) { Movies(source()) }

    private fun theSort() {
        loaded()
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Mu")).fetchSemanticsNodes().isNotEmpty() }
        press(Key.DirectionUp)
    }

    private fun theSorts() {
        theSort()
        press(Key.DirectionCenter)
    }

    /** From the categories, from a title, then under the remote. */
    @Test
    fun howTheMoviesAreSorted() {
        screenshot("movies-sort-categories", then = ::loaded) { Movies(source(sorts = SampleSorting())) }
        screenshot("movies-sort-list", then = { theSort(); press(Key.DirectionDown) }) { Movies(source(sorts = SampleSorting(TitleSort(TitleOrder.YEAR)))) }
        screenshot("movies-sort-button", then = ::theSort) { Movies(source(sorts = SampleSorting())) }
    }

    @Test
    fun theOrdersAtEachLevel() = screenshots("movies-sort-menu", then = ::theSorts) { Movies(source(sorts = SampleSorting(TitleSort(TitleOrder.YEAR, isReversed = true))), level = it) }

    @Test
    fun theOrdersInEachLanguage() = TRANSLATED_LANGUAGES.filter { it != "fr" }.forEach { language ->
        screenshot("movies-sort-menu-$language", then = ::theSorts) { Movies(source(sorts = SampleSorting(TitleSort(TitleOrder.YEAR, isReversed = true))), language) }
        screenshot("movies-sort-button-$language", then = ::theSort) { Movies(source(sorts = SampleSorting(TitleSort(TitleOrder.PROVIDER))), language) }
    }

    @Test
    fun theOrdersFromRightToLeft() = screenshot("movies-sort-menu-rtl", then = ::theSorts) { Movies(source(sorts = SampleSorting()), direction = LayoutDirection.Rtl) }

    @Test
    fun theOrdersInLargeTexts() {
        for ((name, then) in listOf("movies-sort-menu-large" to ::theSorts, "movies-sort-button-large" to ::theSort)) screenshot(name, then = then) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(sorts = SampleSorting(TitleSort(TitleOrder.YEAR, isReversed = true))), "de") }
        }
    }

    @Test
    fun aMovieWithAResume() = screenshot("movies-card-resume", then = ::theCard) { Movies(source()) }

    @Test
    fun aMovieWithoutAResume() = screenshot("movies-card", then = { theList(); press(Key.DirectionCenter) }) { Movies(source()) }

    @Test
    fun aMovieOfWhichNothingIsTold() = screenshot("movies-card-untold", then = { theList(); repeat(3) { press(Key.DirectionRight) }; press(Key.DirectionCenter) }) { Movies(source()) }

    @Test
    fun cardAtEachLevel() = screenshots("movies-card-level", then = ::theCard) { Movies(source(), level = it) }

    @Test
    fun cardFromRightToLeft() = screenshot("movies-card-rtl", then = { theList(); press(Key.DirectionLeft, Key.DirectionCenter) }) { Movies(source(), direction = LayoutDirection.Rtl) }

    @Test
    fun aLongSummaryReadOn() {
        screenshot("movies-card-read-on", then = { theCard(); repeat(3) { press(Key.DirectionDown) } }) { Movies(source()) }
        screenshot("movies-card-read-to-its-end", then = { theCard(); repeat(20) { press(Key.DirectionDown) } }) { Movies(source()) }
        // The longest help, in the largest texts.
        screenshot("movies-card-read-on-large", then = {
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Drame")).fetchSemanticsNodes().isNotEmpty() }
            press(Key.DirectionCenter)
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Beta")).fetchSemanticsNodes().isNotEmpty() }
            press(Key.DirectionRight, Key.DirectionCenter)
            repeat(2) { press(Key.DirectionDown) }
        }) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(), "de") }
        }
    }

    /** The least room there is for the summary. */
    @Test
    fun aLongTitleOnTheCardInLargerTexts() = screenshot("movies-card-long-title-large", then = { theList(); press(Key.DirectionRight, Key.DirectionRight); press(Key.DirectionCenter) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source()) }
    }

    @Test
    fun cardWithinAMargin() = screenshot("movies-card-margin", then = ::theCard) { Movies(source(), margin = 5) }

    @Test
    fun cardInEachLanguage() = TRANSLATED_LANGUAGES.filter { it != "fr" }.forEach { language ->
        screenshot("movies-card-resume-$language", then = {
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Drame")).fetchSemanticsNodes().isNotEmpty() }
            press(Key.DirectionCenter)
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Beta")).fetchSemanticsNodes().isNotEmpty() }
            press(Key.DirectionRight, Key.DirectionCenter)
        }) { Movies(source(), language) }
    }

    @Test
    fun largerTexts() = screenshot("movies-large", then = ::theCard) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source()) }
    }

    private val begun = listOf(BegunMovie(movies[1], MovieResume(5_025_000, 7_200_000, 2)), BegunMovie(movies[5], MovieResume(600_000, null, 1)))

    @Test
    fun wallAtEachLevel() = screenshots("movies-wall", then = ::theListAfterThoseBegun) { Movies(source(begun = begun), level = it) }

    /** Its last row is not whole, and the remote is on it. */
    @Test
    fun theEndOfTheWall() = screenshot("movies-wall-end", then = { theList(); repeat(2) { press(Key.DirectionDown) } }) { Movies(source()) }

    @Test
    fun aLongTitleInTheWall() = screenshot("movies-wall-long-title", then = { theList(); press(Key.DirectionRight, Key.DirectionRight) }) { Movies(source()) }

    @Test
    fun aLongTitleOnTheCard() = screenshot("movies-card-long-title", then = { theList(); press(Key.DirectionRight, Key.DirectionRight); press(Key.DirectionCenter) }) { Movies(source()) }

    @Test
    fun theMoviesBegun() = screenshot("movies-begun", then = ::loaded) { Movies(source(begun = begun)) }

    /** Some favourites, a playlist and one that is empty yet. */
    private fun withLists() = source(begun = begun, lists = SampleOwnLists(listOf(movies[3], movies[0], movies[6]), "Soirée" to listOf(movies[1], movies[7], movies[4], movies[9]), "Hiver" to emptyList()))

    private fun theFavourites() {
        loaded()
        press(Key.DirectionDown)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Delta")).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun thePlaylist() {
        theFavourites()
        press(Key.DirectionDown, Key.DirectionRight)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Thêta")).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun hold() {
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 800) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(MENU_TAG)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun theMenuInThePlaylist() {
        thePlaylist()
        hold()
    }

    private fun theMenuOfPlaylists() {
        theMenuInThePlaylist()
        press(Key.DirectionDown, Key.DirectionDown)
        press(Key.DirectionCenter)
    }

    private fun theEmptyPlaylist() {
        theFavourites()
        press(Key.DirectionDown, Key.DirectionDown)
    }

    private fun theDeletion() {
        theEmptyPlaylist()
        hold()
        press(Key.DirectionDown, Key.DirectionCenter)
        compose.waitUntil(5_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
    }

    /** In each language, then in larger texts. */
    private fun ofTheLists(name: String, then: () -> Unit) {
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("$name-$language", then = then) { Movies(withLists(), language) } }
        screenshot("$name-large", then = then) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(withLists(), "de") }
        }
    }

    @Test
    fun theFavouritesBesideTheirLine() = ofTheLists("movies-favourites", ::theFavourites)

    @Test
    fun aPlaylistOfMovies() {
        screenshot("movies-playlist", then = ::thePlaylist) { Movies(withLists()) }
        screenshot("movies-playlist-light", then = ::thePlaylist) { Movies(withLists(), level = RenderLevel.LIGHT) }
        screenshot("movies-playlist-rtl", then = { theFavourites(); press(Key.DirectionDown, Key.DirectionLeft) }) { Movies(withLists(), direction = LayoutDirection.Rtl) }
    }

    @Test
    fun theMenuOfAMovieInAPlaylist() = ofTheLists("movies-playlist-menu", ::theMenuInThePlaylist)

    @Test
    fun thePlaylistsForAMovie() = ofTheLists("movies-playlist-choice", ::theMenuOfPlaylists)

    @Test
    fun anEmptyPlaylist() = ofTheLists("movies-playlist-empty", ::theEmptyPlaylist)

    @Test
    fun theMenuOfAPlaylist() = screenshot("movies-playlist-line-menu", then = { theEmptyPlaylist(); hold() }) { Movies(withLists()) }

    @Test
    fun theLineThatMakesAPlaylist() = screenshot("movies-playlist-new", then = { theEmptyPlaylist(); press(Key.DirectionDown) }) { Movies(withLists()) }

    @Test
    fun aPlaylistToDelete() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("movies-playlist-delete-$language", then = ::theDeletion) { Movies(withLists(), language) }
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    @Test
    fun aPlaylistToDeleteInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("movies-playlist-delete-large", then = ::theDeletion) { Movies(withLists(), "de") }
    }

    /** Its movies are those of another source, or are gone. */
    @Test
    fun aListTheCatalogueHasNothingOf() {
        fun away() = SampleOwnLists().apply { all.value = listOf(OwnList(OwnLine.Favourites, "", emptyList(), isAway = true)) }
        fun theFavouritesAway() {
            loaded()
            press(Key.DirectionUp, Key.DirectionUp)
            compose.mainClock.advanceTimeBy(500)
        }
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("movies-favourites-away-$language", then = ::theFavouritesAway) { Movies(source(lists = away()), language) } }
    }

    private fun theMenu() {
        loaded()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(500)
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 800) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(MENU_TAG)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theMenuOfAMovieBegun() {
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("movies-begun-menu-$language", then = ::theMenu) { Movies(source(begun = begun), language) } }
        screenshot("movies-begun-menu-light", then = ::theMenu) { Movies(source(begun = begun), level = RenderLevel.LIGHT) }
        screenshot("movies-begun-menu-rtl", then = ::theMenu) { Movies(source(begun = begun), direction = LayoutDirection.Rtl) }
        screenshot("movies-begun-menu-large", then = ::theMenu) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(begun = begun), "de") }
        }
    }

    @Test
    fun aMovieTakenOutOfThoseBegun() = screenshot("movies-begun-left", then = { theMenu(); press(Key.DirectionCenter) }) { Movies(source(begun = begun)) }

    /** That of the second category. */
    private fun theCategoryMenu() {
        loaded()
        press(Key.DirectionDown)
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 800) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(MENU_TAG)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun aCategoryOnItsWay() {
        theCategoryMenu()
        press(Key.DirectionCenter, Key.DirectionUp)
    }

    @Test
    fun theMenuOfACategory() {
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("movies-category-menu-$language", then = ::theCategoryMenu) { Movies(source(), language) } }
        screenshot("movies-category-menu-light", then = ::theCategoryMenu) { Movies(source(), level = RenderLevel.LIGHT) }
        screenshot("movies-category-menu-rtl", then = ::theCategoryMenu) { Movies(source(), direction = LayoutDirection.Rtl) }
        screenshot("movies-category-menu-large", then = ::theCategoryMenu) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(), "de") }
        }
    }

    /** The second category, then the last one. */
    private fun severalTicked() {
        theCategoryMenu()
        press(Key.DirectionDown, Key.DirectionDown)
        press(Key.DirectionCenter)
        press(Key.DirectionDown, Key.DirectionCenter)
    }

    /** What a long OK opens on them. */
    private fun theActionsOnThoseTicked() {
        severalTicked()
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 800) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(MENU_TAG)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun severalCategoriesTicked() {
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("movies-categories-ticked-$language", then = ::severalTicked) { Movies(source(), language) } }
        screenshot("movies-categories-ticked-light", then = ::severalTicked) { Movies(source(), level = RenderLevel.LIGHT) }
        screenshot("movies-categories-ticked-rtl", then = ::severalTicked) { Movies(source(), direction = LayoutDirection.Rtl) }
        screenshot("movies-categories-ticked-large", then = ::severalTicked) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(), "de") }
        }
    }

    @Test
    fun theActionsOnTheCategoriesTicked() {
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("movies-categories-actions-$language", then = ::theActionsOnThoseTicked) { Movies(source(), language) } }
        screenshot("movies-categories-actions-large", then = ::theActionsOnThoseTicked) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(), "de") }
        }
    }

    @Test
    fun severalCategoriesHidden() = screenshot("movies-categories-hidden", then = { theActionsOnThoseTicked(); press(Key.DirectionCenter) }) { Movies(source()) }

    /** The titles begun are left, under which the screen says how the others come back. */
    @Test
    fun everyCategoryHiddenBesideTheMoviesBegun() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("movies-all-hidden-begun-$language", then = { compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(MOVIES_HELP_TAG)).fetchSemanticsNodes().isNotEmpty() } }) { Movies(source(begun = begun, gone = categories.mapNotNullTo(mutableSetOf()) { it.key }), language) }
    }

    @Test
    fun aCategoryThatMoves() {
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("movies-category-moving-$language", then = ::aCategoryOnItsWay) { Movies(source(), language) } }
        screenshot("movies-category-moving-light", then = ::aCategoryOnItsWay) { Movies(source(), level = RenderLevel.LIGHT) }
    }

    @Test
    fun aCategoryHidden() = screenshot("movies-category-hidden", then = { theCategoryMenu(); press(Key.DirectionDown, Key.DirectionCenter) }) { Movies(source()) }

    @Test
    fun everyCategoryHidden() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("movies-all-hidden-$language") { Movies(source(gone = categories.mapNotNullTo(mutableSetOf()) { it.key }), language) }
    }

    @Test
    fun theRowsThatGoBy() = screenshot("movies-wall-letter", then = {
        theList()
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.DirectionDown); advanceEventTime(800) }
        compose.mainClock.advanceTimeBy(100)
    }) { Movies(source()) }

    @Test
    fun wallFromRightToLeft() = screenshot("movies-wall-rtl", then = ::theListAfterThoseBegun) { Movies(source(begun = begun), direction = LayoutDirection.Rtl) }

    @Test
    fun largerTextsInTheWall() = screenshot("movies-wall-large", then = { theList(); press(Key.DirectionRight, Key.DirectionRight) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source()) }
    }

    /** Above it, what is told of the movie that has the remote: nothing for one, all its room for another, in the texts that take the most. */
    @Test
    fun whatIsToldAboveTheWall() {
        screenshot("movies-wall-untold", then = { theList(); repeat(3) { press(Key.DirectionRight) } }) { Movies(source()) }
        screenshot("movies-wall-second-row", then = { theList(); press(Key.DirectionRight, Key.DirectionDown) }) { Movies(source()) }
        screenshot("movies-wall-told-large", then = {
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Drame")).fetchSemanticsNodes().isNotEmpty() }
            press(Key.DirectionCenter)
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Beta")).fetchSemanticsNodes().isNotEmpty() }
            press(Key.DirectionRight, Key.DirectionRight)
        }) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(CatalogueState(MoviesHeld.Part, end = null)), "de") }
        }
    }

    @Test
    fun wallWithinAMargin() {
        screenshot("movies-wall-margin", then = ::theList) { Movies(source(), margin = 5) }
        screenshot("movies-wall-margin-large", then = ::theList) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Movies(source(), margin = 5) }
        }
    }

    @Test
    fun wallOnTheOtherBackgrounds() = CadranBackground.entries.drop(1).forEach { background ->
        screenshot("movies-wall-${background.code}", then = ::theListAfterThoseBegun) { Movies(source(begun = begun), colors = ChosenColors(background = background)) }
    }

    @Test
    fun wallInAnotherAccent() = listOf("light" to 60, "dark" to 250).forEach { (name, hue) ->
        screenshot("movies-wall-accent-$name", then = ::theListAfterThoseBegun) { Movies(source(begun = begun), colors = ChosenColors(freeAccent(hue))) }
    }

    private var engine = FakePlaybackEngine<Surface>()
    private val clock = object : Clock { override fun now() = SAMPLE_TIME }

    /** A movie that plays, at 1:23:45 of two hours and a quarter. */
    private fun player(language: String = "fr", name: String = "Le long voyage de Gamma", fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, words: CatalogueWords = CatalogueWords.MOVIES): @Composable () -> Unit {
        engine = FakePlaybackEngine()
        val player = MoviePlayerSource(
            engine = { engine },
            itemOf = { _, from -> PlaybackItem("http://stream.invalid/1", isRecording = true, startMs = from, isMovable = true) },
            keep = { _, _, _ -> },
            seen = {},
            resumeOf = { null },
            trackLanguages = emptyFlow(),
        )
        return {
            InterfaceLanguage(language) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale), LocalLayoutDirection provides direction,
                    LocalDeviceClock provides clock, LocalCatalogueWords provides words,
                ) {
                    AppScreen { MoviePlayerScreen(player, MovieEntry("13", name, "1", "mkv"), startMs = 5_025_000, RenderLevel.STANDARD, onClose = {}) }
                }
            }
        }
    }

    private fun playing(canMove: Boolean = true, isLengthKnown: Boolean = canMove) {
        compose.waitUntil(5_000) { engine.state.value == PlaybackState.Playing }
        compose.runOnIdle {
            engine.durationMs = if (isLengthKnown) 8_100_000 else null
            engine.isSeekable = canMove
            engine.offerTracks(
                listOf(PlaybackTrack("a1", TrackKind.AUDIO, "fr", null, TrackSound(6, SoundFormat.DOLBY_DIGITAL_PLUS)), PlaybackTrack("a2", TrackKind.AUDIO, "en", "Commentaires", TrackSound(8, SoundFormat.DTS_HD)), PlaybackTrack("s1", TrackKind.SUBTITLE, "fr", null)),
            )
        }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
    }

    @Test
    fun theBarOfAMovieInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("movie-bar-$language", then = { playing() }, content = player(language)) }

    /** The bar of the movies, with the name of the series before that of the episode. */
    @Test
    fun theBarOfAnEpisode() {
        val name = "Les gardiens du phare · S2 E7 · La lampe"
        screenshot("movie-bar-episode-fr", then = { playing() }, content = player(name = name, words = CatalogueWords.SERIES))
        screenshot("movie-bar-episode-de", then = { playing() }, content = player("de", name, words = CatalogueWords.SERIES))
        screenshot("movie-bar-episode-large", then = { playing() }, content = player("de", name, fontScale = 2f, words = CatalogueWords.SERIES))
    }

    /** The network is slow in the middle of it: it is not opened again. */
    @Test
    fun aMovieThatWaits() {
        fun waiting() { playing(); compose.runOnIdle { engine.buffer() }; compose.mainClock.advanceTimeBy(1_200) }
        screenshot("movie-waiting-fr", then = ::waiting, content = player())
        screenshot("movie-waiting-large-de", then = ::waiting, content = player("de", fontScale = 2f))
    }

    @Test
    fun aMovieOpenedAgainAfterAFailure() = screenshot(
        "movie-reconnecting",
        then = { playing(); compose.runOnIdle { engine.loading = true; engine.fail(PlaybackError.NETWORK) }; press(Key.DirectionCenter) },
        content = player(),
    )

    @Test
    fun theBarWhileChoosingWhereToGo() = screenshot("movie-bar-aimed", then = { playing(); press(Key.DirectionUp); repeat(5) { compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionRight) } }; compose.waitForIdle() }, content = player())

    @Test
    fun theBarWhileGoingBackInAPausedMovie() = screenshot("movie-bar-aimed-back", then = { playing(); press(Key.DirectionCenter, Key.DirectionLeft); press(Key.DirectionCenter) }, content = player())

    @Test
    fun theBarFromRightToLeft() = screenshot("movie-bar-rtl", then = { playing(); press(Key.DirectionUp, Key.DirectionRight) }, content = player(direction = LayoutDirection.Rtl))

    @Test
    fun theBarOfAPausedMovie() = screenshot("movie-bar-paused", then = { playing(); press(Key.DirectionCenter) }, content = player())

    /** The picture under it may be of any colour. */
    @Test
    fun whatIsSaidOverALightPicture() = screenshot("movie-sign-light") {
        AppScreen { Box(Modifier.fillMaxSize().background(ComposeColor.White), Alignment.Center) { MovieSign("En pause") } }
    }

    @Test
    fun aMovieThatCannotBeMovedIn() = screenshot("movie-bar-cannot-move", then = { playing(canMove = false) }, content = player())

    /** Its length is told all the same, and when it ends with it. */
    @Test
    fun aMovieThatCannotBeMovedInWithALength() = screenshot("movie-bar-cannot-move-large-de", then = { playing(canMove = false, isLengthKnown = true) }, content = player("de", fontScale = 2f))

    @Test
    fun theSoundUnderTheRemote() = screenshot("movie-bar-sound", then = { playing(); press(Key.DirectionRight, Key.DirectionRight) }, content = player())

    @Test
    fun theSoundsOfAMovie() = screenshot("movie-bar-sounds", then = { playing(); press(Key.DirectionRight, Key.DirectionRight); press(Key.DirectionCenter) }, content = player())

    @Test
    fun theSoundsOfAMovieWithLargerTexts() = screenshot(
        "movie-bar-sounds-large",
        then = { playing(); press(Key.DirectionRight, Key.DirectionRight); press(Key.DirectionCenter) },
        content = player("de", fontScale = 2f),
    )

    @Test
    fun theSoundsOfAMovieFromRightToLeft() = screenshot(
        "movie-bar-sounds-rtl",
        then = { playing(); press(Key.DirectionRight, Key.DirectionRight); press(Key.DirectionCenter) },
        content = player(direction = LayoutDirection.Rtl),
    )

    @Test
    fun theLineOfTheTimeUnderTheRemote() = screenshot("movie-bar-line", then = { playing(); press(Key.DirectionUp) }, content = player())

    @Test
    fun theLineOfTheTimeWithLargerTexts() = screenshot("movie-bar-line-large", then = { playing(); press(Key.DirectionUp) }, content = player("es", fontScale = 2f))

    @Test
    fun theLongestHintWithLargerTexts() = screenshot("movie-bar-large-de", then = { playing() }, content = player("de", fontScale = 2f))

    @Test
    fun theBarWithLargerTexts() = screenshot("movie-bar-large", then = { playing() }, content = player(name = "Le long voyage de Gamma au bout de la nuit et du monde entier", fontScale = 2f))

    @Composable
    private fun FoundWithLists(inset: LiveInset? = null, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr, fontScale: Float = 1f, isFavourite: Boolean = false, movie: MovieEntry = movies[1]) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            AppScreen {
                val lists = remember { SampleOwnLists(if (isFavourite) listOf(movies[1]) else emptyList(), "Soirée" to listOf(movies[1], movies[4]), "Avec les enfants, le dimanche après-midi" to emptyList()) }
                FoundMovieHost(remember { source(lists = lists) }, ShelvedMovie(movie, "Action"), RenderLevel.STANDARD, onBack = {}, onStart = {}, onPlaying = {}, inset = inset)
            }
        }
    }

    private fun onTheFavourite() = press(Key.DirectionDown, Key.DirectionDown)

    private fun onThePlaylists(towards: Key) {
        onTheFavourite()
        press(towards, Key.DirectionCenter)
    }

    /** What its page does with the lists of the profile, beside a channel or not, and the playlists it may go to. */
    @Test
    fun theListsOnThePageOfAMovie() {
        screenshot("movies-card-lists", then = { onTheFavourite(); press(Key.DirectionUp, Key.DirectionUp) }) { FoundWithLists() }
        screenshot("movies-card-lists-favourite", then = ::onTheFavourite) { FoundWithLists(isFavourite = true) }
        screenshot("movies-card-lists-large", then = ::onTheFavourite) { FoundWithLists(fontScale = 2f) }
        screenshot("movies-card-lists-rtl", then = ::onTheFavourite) { FoundWithLists(direction = LayoutDirection.Rtl) }
        screenshot("movies-card-lists-playing", then = ::onTheFavourite) { FoundWithLists(GUIDE_INSET) }
        screenshot("movies-card-lists-playing-large", then = ::onTheFavourite) { FoundWithLists(GUIDE_INSET, "de", fontScale = 2f) }
        // A title on two lines leaves the least room to the summary.
        val longNamed = movies[1].copy(name = "Les chroniques de la vallée perdue et de ses gardiens")
        screenshot("movies-card-lists-playing-long-large", then = ::onTheFavourite) { FoundWithLists(GUIDE_INSET, "de", fontScale = 2f, movie = longNamed) }
        screenshot("movies-card-playlists", then = { onThePlaylists(Key.DirectionRight) }) { FoundWithLists() }
        screenshot("movies-card-playlists-rtl", then = { onThePlaylists(Key.DirectionLeft) }) { FoundWithLists(direction = LayoutDirection.Rtl) }
        screenshot("movies-card-playlists-playing", then = { onThePlaylists(Key.DirectionRight) }) { FoundWithLists(GUIDE_INSET) }
    }

    @Test
    fun theListsOnThePageOfAMovieInEachLanguage() = TRANSLATED_LANGUAGES.filter { it != "fr" }.forEach { language ->
        screenshot("movies-card-lists-$language", then = ::onTheFavourite) { FoundWithLists(language = language) }
    }

    /** From the search, a channel in its window beside it or not: a long title stops before it. */
    @Test
    fun aMovieThatWasFound() = listOf(Triple("movie-found", movies[1], null), Triple("movie-found-playing", movies[2], GUIDE_INSET)).forEach { (name, movie, inset) ->
        screenshot(name) {
            InterfaceLanguage("fr") {
                AppScreen { FoundMovieHost(source(), ShelvedMovie(movie, "Action"), RenderLevel.STANDARD, onBack = {}, onStart = {}, onPlaying = {}, inset = inset) }
            }
        }
    }

    private companion object {
        const val LONG_SUMMARY = "Au bout d’une ligne de chemin de fer que plus aucun train n’emprunte, un chef de gare continue d’annoncer les départs. " +
            "Un soir d’hiver, une voyageuse descend pourtant sur le quai et lui demande la correspondance pour une ville que les cartes ne montrent plus. " +
            "Ensemble, ils remontent la voie à pied, de gare en gare, et chacune leur rend un peu de ce que l’autre avait oublié. " +
            "Mais la neige efface leurs pas à mesure, et quelqu’un, loin derrière eux, rallume une à une les lampes des quais. " +
            "Quand le jour se lève enfin, il ne reste qu’un billet, deux noms, et une horloge qui s’est remise à marcher.\n\nPrix du public d’un festival fictif."
    }
}
