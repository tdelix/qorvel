package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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

/** What the screen of the movies shows and what its keys lead to, over a catalogue of fictive movies. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class MoviesScreenTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val action = MovieCategory("1", "Action")
    private val drama = MovieCategory("2", "Drame")
    private val alpha = MovieEntry("11", "Alpha", "1", "mkv")
    private val beta = MovieEntry("12", "Beta", "1", "mp4")
    private val gamma = MovieEntry("21", "Gamma", "2", "mkv")
    private var all = listOf(alpha, beta, gamma)

    private var catalogue: Flow<CatalogueState> = flowOf(WHOLE)
    private var categories = listOf(action, drama)
    private val resumes = MutableStateFlow(mapOf(beta.key to MovieResume(5_025_000, 7_200_000, 1L)))
    private val missed = MutableStateFlow<MovieResume?>(null)
    private val led = mutableListOf<String>()
    private var asks = 0

    /** What was read of the categories: the key, and whether the first movies alone were wanted. */
    private val reads = mutableListOf<Pair<String?, Boolean>>()

    /** Held back until it completes, for the category of that key. */
    private val slow = mutableMapOf<String?, CompletableDeferred<Unit>>()

    /** False: the rail is over the screen. */
    private var hasRemote by mutableStateOf(true)

    private fun source() = MoviesSource(
        catalogue = flow { asks++; emitAll(catalogue) },
        categories = { categories },
        inCategory = { key, onlyFirst ->
            flow {
                reads += key to onlyFirst
                slow[key]?.await()
                val movies = all.filter { it.categoryKey == key }
                if (movies.size > FIRST) emit(MoviePage(movies.take(FIRST), isWhole = false))
                if (movies.size <= FIRST || !onlyFirst) emit(MoviePage(movies, isWhole = true))
            }
        },
        begun = flowOf(emptyList()),
        resumeOf = { resumes.value[it.key] },
        resumes = { movie -> resumes.map { it[movie.key] }.distinctUntilChanged() },
        posters = MoviePosters({ FakeLogoLoader() }, { null }),
        detailsOf = { details() },
        player = MoviePlayerSource(
            engine = { FakePlaybackEngine() },
            itemOf = { _, _ -> error("no stream here") },
            keep = { _, _, _ -> },
            seen = {},
            resumeOf = { null },
            trackLanguages = emptyFlow(),
        ),
        missed = { movie -> missed.map { late -> late.takeIf { movie == alpha } } },
    )

    private var details: suspend () -> MovieDetails? = { null }

    private lateinit var activity: ActivityController<ComponentActivity>

    private var isShown by mutableStateOf(true)

    private fun show(fontScale: Float = 1f, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr, place: MoviesPlace = MoviesPlace()) {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val source = source()
        activity.get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale), LocalLayoutDirection provides direction) {
                        if (isShown) MoviesScreen(source, RenderLevel.STANDARD, place, onTop = { led += "top" }, hasRemote = hasRemote, onPlay = { movie, from -> led += "play ${movie.name} $from" })
                    }
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    private fun press(key: Key, millis: Long = 50) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun press(first: Key, second: Key) {
        press(first)
        press(second)
    }

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) = compose.waitUntilExactlyOneExists(hasText(text), 5_000)

    private fun awaitTag(tag: String) = compose.waitUntilExactlyOneExists(hasTestTag(tag), 5_000)

    private fun isOn(text: String) = compose.onAllNodes(isFocused() and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun gone(text: String) = compose.waitUntil(5_000) { !exists(text) }

    private fun awaitOn(text: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(text), 5_000)

    private fun status() = compose.onAllNodes(hasTestTag(MOVIES_STATUS_TAG)).fetchSemanticsNodes().flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }.singleOrNull()

    /** The movies of the category the remote is on are beside it, without a key. */
    @Test
    fun theCatalogueIsWaitedForThenTheFirstCategoryShowsWithItsMovies() {
        val state = MutableStateFlow(CatalogueState(MoviesHeld.Nothing, end = null))
        catalogue = state
        show()
        awaitTag(MOVIES_LOADING_TAG)
        await("Chargement des films…")
        state.value = WHOLE
        await("Alpha")
        assertEquals(1, asks)
        assertTrue(isOn("Action"))
        assertTrue(exists("Droite ou OK : films · Gauche ou Retour : menu principal"))
        assertEquals(null, status())
    }

    /** In the middle of the screen before the categories, then beside the name of the one the remote is on; gone with the wait. */
    @Test
    fun aCatalogueThatWaitsForAStreamToCloseSaysSo() {
        val said = "Chargement impossible pour l’instant : la lecture précédente se ferme encore."
        val state = MutableStateFlow(CatalogueState(MoviesHeld.Nothing, end = null, isHeldBack = true))
        catalogue = state
        all = emptyList()
        show()
        await(said)
        assertTrue(!exists("Chargement des films…"))
        state.value = CatalogueState(MoviesHeld.Part, end = null, stored = 1, isHeldBack = true)
        awaitOn("Action")
        await(said)
        assertEquals(said, status())
        state.value = CatalogueState(MoviesHeld.Part, end = null, stored = 1)
        await("Chargement des films…")
        assertTrue(!exists(said))
    }

    @Test
    fun theMoviesFollowTheRemoteFromCategoryToCategory() {
        show()
        await("Alpha")
        press(Key.DirectionDown)
        await("Gamma")
        assertTrue(!exists("Alpha"))
        awaitOn("Drame")
        press(Key.DirectionUp)
        await("Alpha")
        awaitOn("Action")
    }

    /** Nothing is read for the categories a held arrow goes by. */
    @Test
    fun aHeldArrowReadsOnlyWhereItStops() {
        categories = (1..40).map { MovieCategory("$it", "Category $it") }
        all = categories.map { MovieEntry("m${it.key}", "Movie of ${it.key}", it.key, "mkv") }
        show()
        await("Movie of 1")
        press(Key.DirectionDown, millis = 1_500)
        compose.waitUntil(5_000) { reads.size == 2 }
        val stopped = checkNotNull(reads.last().first)
        assertTrue("held far enough: $stopped", stopped.toInt() > 5)
        await("Movie of $stopped")
        awaitOn("Category $stopped")
        assertEquals(2, reads.size)
    }

    /** What was asked for the category before comes too late: it is never shown under the name of another. */
    @Test
    fun theMoviesOfACategoryLeftAreNotShownForTheNextOne() {
        slow["2"] = CompletableDeferred()
        categories = listOf(action, drama, MovieCategory("3", "Comédie"))
        show()
        await("Alpha")
        press(Key.DirectionDown)
        compose.waitUntil(5_000) { reads.any { it.first == "2" } }
        gone("Alpha")
        press(Key.DirectionDown)
        slow.getValue("2").complete(Unit)
        await("Aucun film dans cette catégorie.")
        assertTrue(!exists("Gamma"))
    }

    @Test
    fun rightGoesInTheListAsOkDoesAndLeftComesBackToTheCategory() {
        show()
        await("Alpha")
        press(Key.DirectionDown)
        await("Gamma")
        press(Key.DirectionRight)
        awaitOn("Gamma")
        assertTrue(exists("OK : ouvrir · Gauche ou Retour : catégories"))
        press(Key.DirectionLeft)
        awaitOn("Drame")
        assertTrue("its movies stay beside it", exists("Gamma"))
        press(Key.DirectionCenter)
        awaitOn("Gamma")
        assertEquals(emptyList<String>(), led)
    }

    /** The remote goes in as the movies come; gone on meanwhile, it stays among the categories. */
    @Test
    fun rightBeforeTheMoviesAreReadGoesInOnceTheyAre() {
        slow["2"] = CompletableDeferred()
        show()
        await("Alpha")
        press(Key.DirectionDown, Key.DirectionRight)
        assertTrue(isOn("Drame"))
        slow.getValue("2").complete(Unit)
        awaitOn("Gamma")

        press(Key.DirectionLeft)
        awaitOn("Drame")
        slow["1"] = CompletableDeferred()
        press(Key.DirectionUp, Key.DirectionRight)
        press(Key.DirectionDown)
        slow.getValue("1").complete(Unit)
        await("Gamma")
        awaitOn("Drame")
    }

    @Test
    fun anEmptyCategoryIsNotGoneIn() {
        all = listOf(alpha)
        show()
        await("Alpha")
        press(Key.DirectionDown)
        await("Aucun film dans cette catégorie.")
        press(Key.DirectionRight)
        press(Key.DirectionUp)
        await("Alpha")
        awaitOn("Action")
    }

    /** The first movies of a long list show, then all of them, and the last is reached. */
    @Test
    fun aLongListIsWholeOnceIn() {
        all = (100..999).map { MovieEntry("$it", "Movie $it", "1", "mkv") }
        show()
        await("Movie 100")
        press(Key.DirectionRight)
        awaitOn("Movie 100")
        press(Key.DirectionDown, millis = 4_000)
        assertTrue("past the first ones", compose.onAllNodes(isFocused()).fetchSemanticsNodes().single().config[SemanticsProperties.Text].single().text.removePrefix("Movie ").toInt() > 100 + FIRST)
    }

    /** The categories are there before the movies: those of the one the remote is on come little by little, then are all there. */
    @Test
    fun aFirstReadFillsTheCategoryShownAndSaysThatMoreIsToCome() {
        val state = MutableStateFlow(CatalogueState(MoviesHeld.Nothing, end = null))
        catalogue = state
        all = emptyList()
        show()
        state.value = CatalogueState(MoviesHeld.Part, end = null, stored = 1)
        await("Drame")
        awaitOn("Action")
        await("Chargement des films…")
        assertTrue(!exists("Aucun film dans cette catégorie."))
        all = listOf(beta)
        state.value = CatalogueState(MoviesHeld.Part, end = null, stored = 2)
        await("Beta")
        assertEquals("Les autres films arrivent…", status())
        awaitOn("Action")
        all = listOf(alpha, beta)
        state.value = CatalogueState(WHOLE.held, MoviesLoad.LOADED, stored = 3)
        await("Alpha")
        assertEquals(null, status())
        assertTrue("the first ones alone while it fills", reads.dropLast(1).all { it.second } && !reads.last().second)
    }

    /** Nothing is there of the category yet: the remote goes in with its first movie. */
    @Test
    fun rightOnACategoryThatIsToFillGoesInWithItsFirstMovies() {
        val state = MutableStateFlow(CatalogueState(MoviesHeld.Part, end = null, stored = 1))
        catalogue = state
        all = emptyList()
        show()
        await("Chargement des films…")
        press(Key.DirectionRight)
        assertTrue(isOn("Action"))
        all = listOf(beta)
        state.value = CatalogueState(MoviesHeld.Part, end = null, stored = 2)
        awaitOn("Beta")
    }

    /** A catalogue that stores a batch every fifty milliseconds is not read again each time: once a second at most, empty or not. */
    @Test
    fun aCategoryThatFillsIsReadAgainOnceASecondAtMost() {
        val state = MutableStateFlow(CatalogueState(MoviesHeld.Part, end = null, stored = 1))
        catalogue = state
        all = emptyList()
        show()
        await("Chargement des films…")
        val before = reads.size
        repeat(60) {
            state.value = CatalogueState(MoviesHeld.Part, end = null, stored = it + 2)
            compose.mainClock.advanceTimeBy(50)
        }
        // Three seconds went by.
        assertTrue("read ${reads.size - before} times in three seconds", reads.size - before <= 4)
        all = listOf(beta)
        state.value = CatalogueState(WHOLE.held, MoviesLoad.LOADED, stored = 99)
        await("Beta")
    }

    /** What the remote is in stays as it is: what came meanwhile is told, and there once out of it. */
    @Test
    fun theListTheRemoteIsInDoesNotMoveWhileTheCatalogueFills() {
        val state = MutableStateFlow(CatalogueState(MoviesHeld.Part, end = null, stored = 1))
        catalogue = state
        all = listOf(beta)
        show()
        await("Beta")
        press(Key.DirectionRight)
        awaitOn("Beta")
        all = listOf(alpha, beta)
        state.value = CatalogueState(WHOLE.held, MoviesLoad.LOADED, stored = 2)
        await("D’autres films sont arrivés. Revenez à la catégorie pour les voir.")
        assertTrue(!exists("Alpha"))
        awaitOn("Beta")
        press(Key.DirectionLeft)
        await("Alpha")
        awaitOn("Action")
        assertEquals(null, status())
    }

    @Test
    fun aFirstReadThatWasCutKeepsWhatItReadAndSaysSo() {
        catalogue = flowOf(CatalogueState(MoviesHeld.Part, MoviesLoad.FAILED, stored = 1))
        show()
        await("Alpha")
        assertEquals("Les autres films n’ont pas pu être chargés. Ils seront redemandés à la prochaine ouverture des films.", status())
    }

    /** A newer catalogue put in the place of the one that shows moves nothing under the remote: it is there once out of the list. */
    @Test
    fun aCatalogueReadAgainBehindTheScreenChangesNothingInTheList() {
        val state = MutableStateFlow(CatalogueState(WHOLE.held, end = null))
        catalogue = state
        all = listOf(beta, gamma)
        show()
        await("Beta")
        assertEquals("nothing is said of it", null, status())
        press(Key.DirectionRight)
        awaitOn("Beta")
        val before = reads.size
        all = listOf(alpha, beta, gamma)
        categories = listOf(MovieCategory("3", "Western"), action, drama)
        state.value = WHOLE.copy(replaced = 1)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(3_000)
        assertTrue(!exists("Alpha") && !exists("Western") && isOn("Beta"))
        assertEquals(before, reads.size)
        assertEquals(null, status())
        press(Key.DirectionLeft)
        await("Alpha")
        await("Western")
        awaitOn("Action")
    }

    /** Beside the categories, what it adds shows at once, though the wall holds more than it shows. */
    @Test
    fun aCatalogueReadAgainShowsBesideTheCategories() {
        val state = MutableStateFlow(CatalogueState(WHOLE.held, end = null))
        catalogue = state
        all = (10..40).map { MovieEntry("m$it", "Movie $it", "1", "mkv") }
        show()
        await("Movie 10")
        all = (0 until 6).map { MovieEntry("a$it", "Added $it", "1", "mkv") } + all
        state.value = WHOLE.copy(replaced = 1)
        await("Added 0")
        awaitOn("Action")
    }

    /** The category the remote was on is gone from it, or has another name. */
    @Test
    fun theRemoteIsNotLeftOnACategoryThatANewerCatalogueNoLongerHas() {
        val state = MutableStateFlow(CatalogueState(WHOLE.held, end = null))
        catalogue = state
        show()
        await("Alpha")
        awaitOn("Action")
        categories = listOf(action.copy(name = "Aventure"), drama)
        state.value = WHOLE.copy(replaced = 1)
        awaitOn("Aventure")
        await("Alpha")
        categories = listOf(drama)
        state.value = WHOLE.copy(replaced = 2)
        awaitOn("Drame")
        await("Gamma")
    }

    /** Closed and opened again, on the category it was left on. */
    @Test
    fun theMoviesOpenOnTheCategoryTheyWereLeftOn() {
        show(place = MoviesPlace(LastCategory(drama)))
        await("Gamma")
        awaitOn("Drame")
        assertEquals(listOf<String?>("2"), reads.map { it.first })
    }

    /** Back from the movie that played over them: at once, on it. */
    @Test
    fun theScreenComesBackFromAMovieAsItWas() {
        show()
        await("Alpha")
        press(Key.DirectionRight)
        awaitOn("Alpha")
        press(Key.DirectionRight, Key.DirectionCenter)
        awaitTag(MOVIES_CARD_TAG)
        isShown = false
        compose.waitForIdle()
        isShown = true
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_RESUME_TAG), 5_000)
        press(Key.DirectionLeft)
        awaitOn("Beta")
        assertEquals(1, reads.size)
    }

    @Test
    fun aFailureIsToldAndOkAsksAgain() {
        catalogue = flow { emit(if (asks == 1) CatalogueState(MoviesHeld.Nothing, MoviesLoad.FAILED) else WHOLE) }
        show()
        awaitTag(MOVIES_FAILED_TAG)
        assertTrue(exists("Les films n’ont pas pu être chargés. Vérifiez la connexion, puis réessayez."))
        press(Key.DirectionCenter)
        await("Drame")
        assertEquals(2, asks)
    }

    @Test
    fun aSourceWithoutMoviesSaysSoAndLeftLeaves() {
        catalogue = flowOf(CatalogueState(MoviesHeld.Nothing, MoviesLoad.UNSUPPORTED))
        show()
        awaitTag(MOVIES_FAILED_TAG)
        assertTrue(exists("Cette source n’a pas de films. Seules les sources Xtream en ont."))
        press(Key.DirectionLeft)
        assertEquals(listOf("top"), led)
    }

    @Test
    fun anEmptyCatalogueSaysSo() {
        categories = emptyList()
        show()
        awaitTag(MOVIES_EMPTY_TAG)
        assertTrue(exists("Cette source n’a aucun film."))
    }

    private fun help() = compose.onNode(hasTestTag(MOVIES_HELP_TAG)).fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    private fun back() {
        compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** The arrow to the start and Back both lead there. */
    private fun assertLeadsToTheMenu(help: String, towardsStart: Key = Key.DirectionLeft) {
        assertEquals(help, help())
        press(towardsStart)
        assertEquals(listOf("top"), led)
        back()
        assertEquals(listOf("top", "top"), led)
    }

    @Test
    fun theHelpOfWhatStillLoadsLeadsToTheMenu() {
        catalogue = flowOf(CatalogueState(MoviesHeld.Nothing, end = null))
        show()
        await("Chargement des films…")
        assertLeadsToTheMenu("Gauche ou Retour : menu principal")
    }

    @Test
    fun theHelpOfAFailureSaysToTryAgainToo() {
        catalogue = flowOf(CatalogueState(MoviesHeld.Nothing, MoviesLoad.FAILED))
        show()
        awaitTag(MOVIES_FAILED_TAG)
        assertLeadsToTheMenu("OK : réessayer · Gauche ou Retour : menu principal")
    }

    @Test
    fun theHelpOfASourceWithoutMoviesLeadsToTheMenu() {
        catalogue = flowOf(CatalogueState(MoviesHeld.Nothing, MoviesLoad.UNSUPPORTED))
        show()
        awaitTag(MOVIES_FAILED_TAG)
        assertLeadsToTheMenu("Gauche ou Retour : menu principal")
    }

    @Test
    fun theHelpOfAnEmptyCatalogueLeadsToTheMenuRightToLeftToo() {
        categories = emptyList()
        show(direction = LayoutDirection.Rtl)
        awaitTag(MOVIES_EMPTY_TAG)
        assertLeadsToTheMenu("Droite ou Retour : menu principal", towardsStart = Key.DirectionRight)
    }

    /** The rail has its own help. */
    @Test
    fun noHelpUnderTheRail() {
        categories = emptyList()
        hasRemote = false
        show()
        awaitTag(MOVIES_EMPTY_TAG)
        assertEquals(0, compose.onAllNodes(hasTestTag(MOVIES_HELP_TAG)).fetchSemanticsNodes().size)
    }

    @Test
    fun okOnAMovieOpensTheCardWithoutAResumeToPlay() {
        show()
        await("Alpha")
        press(Key.DirectionCenter)
        awaitOn("Alpha")
        press(Key.DirectionCenter)
        awaitTag(MOVIES_PLAY_TAG)
        assertTrue(compose.onAllNodes(hasTestTag(MOVIES_RESUME_TAG)).fetchSemanticsNodes().isEmpty())
        press(Key.DirectionCenter)
        assertEquals(listOf("play Alpha null"), led)
    }

    /** A screen reader is told what OK does on a category. */
    /** The provider was not asked, the app being behind: it is again in front, once, and no more when it told. */
    @Test
    fun theCardAsksAgainForItsDetailsAsTheAppComesBackInFront() {
        var asked = 0
        details = { if (++asked == 1) null else MovieDetails("Un train part à l’aube.", null, null) }
        show()
        awaitOn("Action")
        press(Key.DirectionRight)
        awaitOn("Alpha")
        press(Key.DirectionCenter)
        awaitTag(MOVIES_CARD_TAG)
        repeat(2) {
            compose.runOnIdle { activity.pause().stop() }
            compose.runOnIdle { activity.restart().resume() }
            await("Un train part à l’aube.")
        }
        assertEquals(2, asked)
    }

    @Test
    fun aCategorySaysWhatOkDoes() {
        show()
        await("Alpha")
        assertEquals("voir ses films", compose.onNode(hasText("Action") and isFocused()).fetchSemanticsNode().config[SemanticsActions.OnClick].label)
    }

    @Test
    fun aMovieThatStoppedOffersToResumeThereOrFromItsStart() {
        show()
        await("Beta")
        press(Key.DirectionCenter)
        awaitOn("Alpha")
        press(Key.DirectionRight, Key.DirectionCenter)
        awaitTag(MOVIES_RESUME_TAG)
        assertTrue(exists("Reprendre à 1:23:45"))
        assertTrue(exists("Depuis le début"))
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_RESUME_TAG), 5_000)
        press(Key.DirectionCenter)
        assertEquals(listOf("play Beta 5025000"), led)
        press(Key.DirectionDown, Key.DirectionCenter)
        assertEquals("play Beta 0", led.last())
    }

    /** The card of [movie], among those of its category. */
    private fun openCard(movie: MovieEntry) {
        show()
        await("Beta")
        press(Key.DirectionCenter)
        awaitOn("Alpha")
        if (movie == beta) press(Key.DirectionRight)
        press(Key.DirectionCenter)
        awaitTag(MOVIES_CARD_TAG)
    }

    private fun awaitOnTag(tag: String) = compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(tag), 5_000)

    @Test
    fun aMovieStoppedOnAnotherDeviceIsResumedWithItsName() {
        resumes.value = mapOf(beta.key to MovieResume(2_530_000, 7_200_000, 1L, "Salon"))
        openCard(beta)
        await("Reprendre à 42:10 (Salon)")
        assertTrue(exists("Depuis le début"))
        awaitOnTag(MOVIES_RESUME_TAG)
        resumes.value = mapOf(beta.key to MovieResume(2_530_000, 7_200_000, 1L, "The television of  the living room\nupstairs"))
        await("Reprendre à 42:10 (The television of the li…)")
        resumes.value = mapOf(beta.key to MovieResume(2_530_000, 7_200_000, 1L, " "))
        await("Reprendre à 42:10")
        awaitOnTag(MOVIES_RESUME_TAG)
    }

    /** What another device tells while the card shows changes what the buttons say, never which one the remote is on. */
    @Test
    fun theRemoteStaysWhereItIsAsAnotherDeviceStopsTheMovie() {
        openCard(alpha)
        awaitOnTag(MOVIES_PLAY_TAG)
        resumes.value = mapOf(alpha.key to MovieResume(2_530_000, 7_200_000, 1L, "Salon"))
        await("Depuis le début")
        awaitOnTag(MOVIES_RESUME_TAG)
        press(Key.DirectionDown)
        awaitOnTag(MOVIES_FROM_START_TAG)
        resumes.value = mapOf(alpha.key to MovieResume(2_560_000, 7_200_000, 2L, "Salon"))
        await("Reprendre à 42:40 (Salon)")
        awaitOnTag(MOVIES_FROM_START_TAG)
        // Seen to its end there: the button under the remote goes.
        resumes.value = emptyMap()
        awaitOnTag(MOVIES_PLAY_TAG)
        press(Key.DirectionCenter)
        assertEquals(listOf("play Alpha null"), led)
    }

    /** It was heard of once the movie had gone on here from an older place: it is said, under the remote's button, and one press away. */
    @Test
    fun whereAnotherDeviceWasHeardOfTooLateIsOneMoreButton() {
        resumes.value = mapOf(alpha.key to MovieResume(600_000, 7_200_000, 3L))
        openCard(alpha)
        awaitOnTag(MOVIES_RESUME_TAG)
        assertFalse(exists("Reprendre à 42:10 (Salon)"))
        missed.value = MovieResume(2_530_000, 7_200_000, 2L, "Salon")
        await("Reprendre à 42:10 (Salon)")
        awaitOnTag(MOVIES_RESUME_TAG)
        press(Key.DirectionDown)
        awaitOnTag(MOVIES_MISSED_TAG)
        press(Key.DirectionCenter)
        assertEquals(listOf("play Alpha 2530000"), led)
    }

    /** That device ended the movie, or this one went on from there: the button goes, and the remote is not lost with it. */
    @Test
    fun theRemoteComesBackToTheFirstButtonAsThatOneGoes() {
        resumes.value = mapOf(alpha.key to MovieResume(600_000, 7_200_000, 3L))
        missed.value = MovieResume(2_530_000, 7_200_000, 2L, "Salon")
        openCard(alpha)
        awaitOnTag(MOVIES_RESUME_TAG)
        await("Reprendre à 42:10 (Salon)")
        press(Key.DirectionDown)
        awaitOnTag(MOVIES_MISSED_TAG)
        missed.value = null
        awaitOnTag(MOVIES_RESUME_TAG)
        // Elsewhere, the remote stays.
        missed.value = MovieResume(2_530_000, 7_200_000, 2L, "Salon")
        await("Reprendre à 42:10 (Salon)")
        press(Key.DirectionDown, Key.DirectionDown)
        awaitOnTag(MOVIES_FROM_START_TAG)
        missed.value = null
        compose.waitUntil(5_000) { !exists("Reprendre à 42:10 (Salon)") }
        awaitOnTag(MOVIES_FROM_START_TAG)
    }

    /** That place is the one the movie goes on from, or close to it. */
    @Test
    fun nothingIsSaidOfWhereAnotherDeviceWasOnceTheMovieIsThere() {
        missed.value = MovieResume(2_530_000, 7_200_000, 2L, "Salon")
        resumes.value = mapOf(alpha.key to MovieResume(2_540_000, 7_200_000, 3L))
        openCard(alpha)
        awaitOnTag(MOVIES_RESUME_TAG)
        assertTrue(compose.onAllNodes(hasTestTag(MOVIES_MISSED_TAG)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun leftGoesUpOneLevelAtATimeThenLeaves() {
        show()
        await("Beta")
        press(Key.DirectionCenter)
        awaitOn("Alpha")
        press(Key.DirectionRight, Key.DirectionCenter)
        awaitTag(MOVIES_CARD_TAG)
        press(Key.DirectionLeft)
        awaitTag(MOVIES_LIST_TAG)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Beta"), 5_000)
        press(Key.DirectionLeft)
        awaitOn("Alpha")
        press(Key.DirectionLeft)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Action"), 5_000)
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionLeft)
        assertEquals(listOf("top"), led)
    }

    /** One press, one level, however long it is held. */
    @Test
    fun heldTheArrowGoesUpOneLevelAlone() {
        show()
        await("Beta")
        press(Key.DirectionCenter)
        awaitOn("Alpha")
        press(Key.DirectionLeft, millis = 1_500)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Action"), 5_000)
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionLeft, millis = 1_500)
        assertEquals(listOf("top"), led)
    }

    /** Right to left, the start is on the right. */
    @Test
    fun rightToLeftTheOtherArrowGoesUp() {
        show(direction = LayoutDirection.Rtl)
        await("Alpha")
        assertTrue(exists("Gauche ou OK : films · Droite ou Retour : menu principal"))
        press(Key.DirectionLeft)
        awaitOn("Alpha")
        press(Key.DirectionCenter)
        await("OK : lire · Droite ou Retour : revenir")
        press(Key.DirectionRight)
        awaitOn("Alpha")
        press(Key.DirectionRight)
        awaitOn("Action")
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionRight)
        assertEquals(listOf("top"), led)
    }

    /** The remote is back where it was, on a category it only went by. */
    @Test
    fun theRailGivesTheScreenBackAsItWas() {
        show()
        await("Drame")
        press(Key.DirectionDown)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Drame"), 5_000)
        underTheRail()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Drame"), 5_000)
    }

    /** Nothing is above the first line: Up, held too, stays on it. */
    @Test
    fun upFromTheFirstCategoryStaysThere() {
        show()
        await("Alpha")
        press(Key.DirectionUp)
        press(Key.DirectionUp, millis = 1_500)
        awaitOn("Action")
        assertTrue(!exists("Rechercher"))
        press(Key.DirectionRight)
        awaitOn("Alpha")
        assertEquals(emptyList<String>(), led)
    }

    private fun underTheRail() {
        hasRemote = false
        compose.waitForIdle()
        hasRemote = true
        compose.waitForIdle()
    }

    /** What is read under the rail does not take the remote from it. */
    @Test
    fun theCatalogueThatComesUnderTheRailLeavesItTheRemote() {
        val state = MutableStateFlow(CatalogueState(MoviesHeld.Nothing, end = null))
        catalogue = state
        hasRemote = false
        show()
        state.value = WHOLE
        await("Drame")
        assertTrue(!isOn("Action"))
        hasRemote = true
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Action"), 5_000)
    }

    @Test
    fun largeTextsStillShowTheCard() {
        show(fontScale = 2f)
        await("Beta")
        press(Key.DirectionCenter)
        awaitOn("Alpha")
        press(Key.DirectionRight, Key.DirectionCenter)
        awaitTag(MOVIES_RESUME_TAG)
    }

    private companion object {
        val WHOLE = CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)

        /** The first movies of a list, read before the others. */
        const val FIRST = 60
    }
}
