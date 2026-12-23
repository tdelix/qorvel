package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.WithinScreenMargin
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.MAX_FONT_SCALE
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The wall of the movies: where the remote goes in it, what is asked for its posters and what they show. Fictive movies. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class MoviesWallTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var categories = listOf(MovieCategory("1", "Action"))
    private var all = movies(12)
    private val begun = MutableStateFlow(emptyList<BegunMovie>())

    /** The movies whose address was read. */
    private val addressed = mutableListOf<String>()
    private var loader: LogoLoader = Waiting()
    private var isShown by mutableStateOf(true)
    private var fontScale = 1f
    private var margin = 0

    private fun movies(count: Int, category: String = "1") = (1..count).map { MovieEntry("$category-$it", "Film ${it.toString().padStart(4, '0')}", category, "mkv") }

    /** Never ends. */
    private class Waiting : LogoLoader {
        override fun cached(logo: Logo, px: Int): ImageBitmap? = null
        override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = awaitCancellation()
    }

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr, place: MoviesPlace = MoviesPlace()) {
        val source = MoviesSource(
            catalogue = flowOf(CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)),
            categories = { categories },
            inCategory = { key, _ -> flowOf(MoviePage(all.filter { it.categoryKey == key }, isWhole = true)) },
            begun = begun,
            resumeOf = { movie -> begun.value.firstOrNull { it.movie == movie }?.resume },
            posters = MoviePosters({ loader }) { addressed += it.key; address(it) }.also { it.retryAfter = RETRY_AFTER },
            detailsOf = { null },
            player = MoviePlayerSource({ FakePlaybackEngine() }, { _, _ -> error("no stream here") }, { _, _, _ -> }, {}, { null }, emptyFlow()),
        )
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        WithinScreenMargin(margin) { if (isShown) MoviesScreen(source, RenderLevel.STANDARD, place, onTop = {}, onSearch = {}, onPlay = { _, _ -> }) }
                    }
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    private fun address(movie: MovieEntry) = Logo.of("http://poster.invalid/${movie.key}.jpg").takeIf { movie.key != "1-2" }

    private fun press(key: Key, millis: Long = 50) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    /** What the remote is on. */
    private fun on() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    private fun awaitOn(text: String) = until({ "on ${on()}, not on $text" }) { on() == listOf(text) }

    private fun until(what: () -> String, isSo: () -> Boolean) = try {
        compose.waitUntil(5_000, isSo)
    } catch (e: ComposeTimeoutException) {
        throw AssertionError(what(), e)
    }

    private fun film(number: Int) = "Film ${number.toString().padStart(4, '0')}"

    private fun enter() {
        compose.waitUntilExactlyOneExists(hasText(film(1)), 5_000)
        press(Key.DirectionRight)
        awaitOn(film(1))
    }

    private fun texts(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun boundsOf(number: Int) = compose.onNode(hasText(film(number))).getBoundsInRoot()

    @Test
    fun theArrowsGoFromOnePosterToTheNextAndDownToTheLastOfARowThatIsNotWhole() {
        show()
        enter()
        repeat(4) { press(Key.DirectionRight) }
        awaitOn(film(5))
        press(Key.DirectionRight)
        awaitOn(film(5))
        press(Key.DirectionDown)
        awaitOn(film(10))
        press(Key.DirectionDown)
        awaitOn(film(12))
        press(Key.DirectionDown)
        awaitOn(film(12))
        press(Key.DirectionUp)
        awaitOn(film(7))
        press(Key.DirectionUp)
        awaitOn(film(2))
        press(Key.DirectionUp)
        awaitOn(film(2))
    }

    @Test
    fun theWallDoesNotMoveAsTheRemoteComesInNorDoItsRowsStopHalfway() {
        show()
        compose.waitUntilExactlyOneExists(hasText(film(1)), 5_000)
        val before = boundsOf(1)
        enter()
        assertEquals(before, boundsOf(1))
        val second = boundsOf(6)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        awaitOn(film(11))
        assertEquals("the last row is where the second was", second, boundsOf(11))
        assertEquals(before, boundsOf(6))
    }

    @Test
    fun aTitleIsUnderEachPosterAndHowManyThereAreShows() {
        show()
        compose.waitUntilExactlyOneExists(hasText("12 films"), 5_000)
        assertTenWholeWithTheirTitles()
        assertEquals(0, texts(MOVIES_LETTER_TAG))
    }

    /** In the largest texts as well, and within a margin: the posters stay ten, with two lines under each, above the keys. */
    @Test
    fun tenAreInSightWholeWithTheirTitlesInTheLargestTextsAndWithinAMargin() {
        all = movies(12).map { it.copy(name = "${it.name} ${"long ".repeat(20)}") }
        fontScale = 2f
        margin = 10
        show()
        compose.waitUntil(5_000) { texts(MOVIES_NAME_TAG) >= 10 }
        assertTenWholeWithTheirTitles()
        val one = Density(1f, MAX_FONT_SCALE * (1 - 2 * margin / 100f)).run { (14.sp * 1.2f).toPx() }
        compose.onAllNodes(hasTestTag(MOVIES_NAME_TAG), useUnmergedTree = true).fetchSemanticsNodes().forEach { assertTrue("one line: ${it.size}", it.size.height > one * 1.5f) }
    }

    private fun assertTenWholeWithTheirTitles() {
        val wall = compose.onNode(hasTestTag(MOVIES_LIST_TAG)).fetchSemanticsNode().boundsInRoot
        val names = compose.onAllNodes(hasTestTag(MOVIES_NAME_TAG), useUnmergedTree = true).fetchSemanticsNodes().filter { it.boundsInRoot.top < wall.bottom && it.boundsInRoot.height > 0 }
        assertEquals(10, names.size)
        names.forEach { node -> assertEquals("cut: ${node.boundsInRoot} in $wall", node.size.height.toFloat(), node.boundsInRoot.height, 0.5f) }
        val title = compose.onNode(hasTestTag(MOVIES_TITLE_TAG)).fetchSemanticsNode().boundsInRoot
        assertTrue("the title $title far from the wall $wall", wall.top - title.bottom in 0f..20f)
        val help = compose.onNode(hasTestTag(MOVIES_HELP_TAG)).fetchSemanticsNode().boundsInRoot
        assertTrue("the wall $wall over the keys $help", wall.bottom <= help.top)
    }

    /** The label of the provider is not shown, nor said, nor the letter that goes by; what is searched is the name as delivered. */
    @Test
    fun theLabelOfTheProviderIsNowhereToBeRead() {
        all = listOf(MovieEntry("1-1", "|FR| Alpha", "1", "mkv"), MovieEntry("1-2", "FR - It", "1", "mkv"), MovieEntry("1-3", "It - Chapter Two", "1", "mkv"))
        show()
        compose.waitUntilExactlyOneExists(hasText("Alpha"), 5_000)
        press(Key.DirectionRight)
        awaitOn("Alpha")
        press(Key.DirectionRight)
        awaitOn("It")
        press(Key.DirectionRight)
        awaitOn("It - Chapter Two")
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        awaitOn("Alpha")
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(hasText("Alpha") and hasTestTag(MOVIES_CARD_TAG), 5_000)
    }

    /** One press, one level: held from the third column, it stops at the first. */
    @Test
    fun heldTheArrowToTheStartStopsAtTheFirstColumn() {
        show()
        enter()
        repeat(2) { press(Key.DirectionRight) }
        awaitOn(film(3))
        press(Key.DirectionLeft, millis = 2_000)
        awaitOn(film(1))
        press(Key.DirectionLeft)
        awaitOn("Action")
    }

    @Test
    fun rightToLeftTheFirstColumnIsOnTheRight() {
        show(LayoutDirection.Rtl)
        compose.waitUntilExactlyOneExists(hasText(film(1)), 5_000)
        press(Key.DirectionLeft)
        awaitOn(film(1))
        press(Key.DirectionLeft)
        awaitOn(film(2))
        press(Key.DirectionRight)
        awaitOn(film(1))
        press(Key.DirectionRight)
        awaitOn("Action")
    }

    /** Ten posters, those in sight, once the remote rests. */
    @Test
    fun nothingIsReadForThePostersThatGoBy() {
        all = movies(600)
        show()
        enter()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals((1..10).map { "1-$it" }, addressed)
        addressed.clear()

        press(Key.DirectionDown, millis = 4_000)
        until({ "on ${on()}, nothing read" }) { addressed.size >= 10 }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val stopped = on().single().removePrefix("Film ").toInt()
        assertTrue("held far enough: $stopped", stopped > 100)
        assertEquals("those in sight", ((stopped - 5) until (stopped + 5)).map { "1-$it" }, addressed)
        assertEquals(0, texts(MOVIES_LETTER_TAG))
    }

    @Test
    fun theFirstLetterShowsWhileTheRowsGoBy() {
        all = movies(600)
        show()
        enter()
        compose.mainClock.autoAdvance = false
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.DirectionDown); advanceEventTime(2_000) }
        compose.mainClock.advanceTimeBy(100)
        assertEquals(1, texts(MOVIES_LETTER_TAG))
        assertEquals("read while the arrow is down", emptyList<String>(), addressed.filter { it.removePrefix("1-").toInt() > 10 })
        compose.mainClock.autoAdvance = true
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.DirectionDown) }
        compose.waitForIdle()
        assertEquals(0, texts(MOVIES_LETTER_TAG))
    }

    @Test
    fun nothingIsReadForTheCategoriesThatGoBy() {
        categories = (1..40).map { MovieCategory("$it", "Category $it") }
        all = categories.flatMap { movies(10, it.key!!) }
        show()
        compose.waitUntilExactlyOneExists(hasText(film(1)), 5_000)
        press(Key.DirectionDown, millis = 1_500)
        compose.waitUntil(5_000) { addressed.size >= 10 }
        assertEquals("those of the one it stopped on", 1, addressed.map { it.substringBefore('-') }.distinct().size)
        assertTrue(addressed.none { it.startsWith("1-") })
    }

    @Test
    fun aPosterIsAwaitedThenThereOrMissing() {
        all = movies(3)
        val answers = FakeLogoLoader()
        loader = answers
        show()
        enter()
        compose.waitUntil(5_000) { texts(POSTER_MISSING_TAG) == 1 }
        assertEquals(2, texts(POSTER_AWAITED_TAG))
        answers.answer(checkNotNull(address(all[0]))).complete(ImageBitmap(100, 150))
        compose.waitUntil(5_000) { texts(POSTER_READ_TAG) == 1 }
        awaitOn(film(1))
        press(Key.DirectionRight)
        awaitOn(film(2))
    }

    /** Refused, a poster is asked for once more when its rest is over, as long as it shows: once, and nothing more if that fails too. */
    @Test
    fun aPosterThatCouldNotBeHadComesBackByItselfOnceItsRestIsOver() {
        all = movies(1)
        val asked = AtomicInteger()
        loader = object : LogoLoader {
            override fun cached(logo: Logo, px: Int): ImageBitmap? = null
            override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = if (asked.incrementAndGet() == 1) null else ImageBitmap(100, 150)
        }
        show()
        compose.waitUntil(5_000) { texts(POSTER_READ_TAG) == 1 }
        assertEquals(2, asked.get())
    }

    @Test
    fun aPosterThatFailsAgainIsNotAskedForAThirdTimeWhileItShows() {
        all = movies(1)
        val asked = AtomicInteger()
        loader = object : LogoLoader {
            override fun cached(logo: Logo, px: Int): ImageBitmap? = null
            override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = null.also { asked.incrementAndGet() }
        }
        show()
        compose.waitUntil(5_000) { asked.get() == 2 }
        compose.mainClock.advanceTimeBy(RETRY_AFTER.inWholeMilliseconds * 10)
        compose.waitForIdle()
        assertEquals(2, asked.get())
    }

    @Test
    fun theMoviesBegunComeFirstAndSayWhereTheyStopped() {
        begun.value = listOf(BegunMovie(all[6], MovieResume(5_025_000, 7_200_000, 2)), BegunMovie(all[2], MovieResume(60_000, null, 1)))
        show()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("À reprendre"), 5_000)
        compose.waitUntilExactlyOneExists(hasText("2 films"), 5_000)
        press(Key.DirectionRight)
        awaitOn(film(7))
        assertEquals("commencé, arrêté à 1:23:45", compose.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        press(Key.DirectionRight)
        awaitOn(film(3))
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        awaitOn("À reprendre")
        press(Key.DirectionDown)
        awaitOn("Action")
        compose.waitUntilExactlyOneExists(hasText("12 films"), 5_000)
    }

    /** What it was left on, a category, comes before those begun. */
    @Test
    fun theMoviesBegunDoNotTakeTheRemoteFromTheCategoryItWasLeftOn() {
        begun.value = listOf(BegunMovie(all[6], MovieResume(5_025_000, 7_200_000, 2)))
        show(place = MoviesPlace(LastCategory(categories.single())))
        awaitOn("Action")
        press(Key.DirectionUp)
        awaitOn("À reprendre")
    }

    /** Back from a movie far down: on it, in the row it was in. */
    @Test
    fun theWallComesBackAsItWas() {
        all = movies(200)
        show()
        enter()
        repeat(6) { press(Key.DirectionDown) }
        press(Key.DirectionUp)
        awaitOn(film(26))
        val before = boundsOf(26)
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), 5_000)
        isShown = false
        compose.waitForIdle()
        isShown = true
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), 5_000)
        press(Key.DirectionLeft)
        awaitOn(film(26))
        assertEquals(before, boundsOf(26))
    }
}

private val RETRY_AFTER = 300.milliseconds
