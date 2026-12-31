package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.screenshot.TextScales
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the page of a movie shows of what its provider tells, and how a long summary is read. Fictive movies. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class MovieFactsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val alpha = MovieEntry("11", "Alpha", "1", "mkv")
    private val beta = MovieEntry("12", "Beta", "1", "mp4")
    private var all = listOf(alpha, beta)
    private val stopped = MovieResume(5_025_000, 7_200_000, 1L)
    private var begun = emptyList<BegunMovie>()

    private val asked = mutableListOf<String>()
    private val stoppedAsking = mutableListOf<String>()
    private val answer = CompletableDeferred<MovieDetails?>()
    private val short = MovieDetails("Un résumé fictif.", 112.minutes, 2019)
    private val long = short.copy(summary = (1..160).joinToString(" ") { "mot$it" } + " dernier.")

    private val led = mutableListOf<String>()

    private fun show(fontScale: Float = 1f, language: String = "fr", inset: LiveInset? = null) {
        // The width of a text would depend on the tests run before.
        TextScales.forget()
        val source = MoviesSource(
            catalogue = flowOf(CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)),
            categories = { listOf(MovieCategory("1", "Action")) },
            inCategory = { _, _ -> flowOf(MoviePage(all, isWhole = true)) },
            begun = flowOf(begun),
            resumeOf = { movie -> stopped.takeIf { movie.key == beta.key } },
            posters = MoviePosters({ FakeLogoLoader() }, { null }),
            detailsOf = { movie ->
                asked += movie.key
                try {
                    answer.await()
                } finally {
                    if (!answer.isCompleted) stoppedAsking += movie.key
                }
            },
            player = MoviePlayerSource({ FakePlaybackEngine() }, { _, _ -> error("no stream here") }, { _, _, _ -> }, {}, { null }, emptyFlow()),
        )
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        if (inset != null) FoundMovieHost(source, ShelvedMovie(beta, "Action"), RenderLevel.STANDARD, onBack = {}, onStart = {}, onPlaying = {}, inset = inset)
                        else MoviesScreen(source, RenderLevel.STANDARD, MoviesPlace(), onTop = {}, onPlay = { movie, from -> led += "play ${movie.name} $from" })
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

    private fun awaitOn(tag: String) = compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(tag), 5_000)

    /** The page of [movie], from the wall. */
    private fun openPage(movie: MovieEntry) {
        compose.waitUntilExactlyOneExists(hasText(all.first().name), 5_000)
        press(Key.DirectionRight)
        repeat(all.indexOf(movie)) { press(Key.DirectionRight) }
        compose.waitUntilExactlyOneExists(isFocused() and hasText(movie.name), 5_000)
        assertEquals("asked for by the wall", emptyList<String>(), asked)
        press(Key.DirectionCenter)
        awaitOn(if (movie == beta) MOVIES_RESUME_TAG else MOVIES_PLAY_TAG)
    }

    private fun boundsOf(tag: String): Rect = compose.onNode(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun exists(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    /** How far the summary is read, and how far it goes. */
    private fun reading() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and hasTestTag(MOVIES_SUMMARY_TAG), useUnmergedTree = true)
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].let { it.value() to it.maxValue() }

    @Test
    fun whatIsToldComesUnderTheButtonsWhichStayWhereTheyWereWithTheRemote() {
        show()
        openPage(beta)
        press(Key.DirectionDown)
        awaitOn(MOVIES_FROM_START_TAG)
        assertFalse(has(MOVIES_FACTS_TAG))
        val before = listOf(MOVIES_CARD_TAG, MOVIES_RESUME_TAG, MOVIES_FROM_START_TAG).map(::boundsOf)
        answer.complete(short)
        compose.waitUntil(5_000) { has(MOVIES_FACTS_TAG) }
        assertEquals(before, listOf(MOVIES_CARD_TAG, MOVIES_RESUME_TAG, MOVIES_FROM_START_TAG).map(::boundsOf))
        awaitOn(MOVIES_FROM_START_TAG)
        assertTrue(boundsOf(MOVIES_FACTS_TAG).top >= before.last().bottom)
        assertTrue(exists("2019 · 1 h 52 min") && exists("Un résumé fictif."))
        assertFalse("it is whole", exists("Haut et bas"))
        listOf("2019 · 1 h 52 min", "Un résumé fictif.").forEach {
            assertEquals("read aloud as it comes: $it", LiveRegionMode.Polite, compose.onNode(hasText(it)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        }
        press(Key.DirectionUp)
        awaitOn(MOVIES_RESUME_TAG)
        assertEquals(listOf(beta.key), asked)
    }

    @Test
    fun theButtonsStartWhereTheTitleDoesWithTheRemoteOnThemOrNot() {
        show()
        openPage(beta)
        fun places() = listOf(MOVIES_RESUME_TAG, MOVIES_FROM_START_TAG).map(::boundsOf)
        val before = places()
        assertEquals(List(2) { boundsOf(MOVIES_CARD_TAG).left }, before.map { it.left })
        press(Key.DirectionDown)
        awaitOn(MOVIES_FROM_START_TAG)
        assertEquals(before, places())
    }

    @Test
    fun aPageThatClosesStopsWhatItAskedFor() {
        show()
        openPage(alpha)
        assertEquals(listOf(alpha.key), asked)
        press(Key.DirectionLeft)
        compose.waitUntil(5_000) { stoppedAsking == listOf(alpha.key) }
    }

    @Test
    fun nothingToldLeavesThePageAsItWas() {
        answer.complete(null)
        show()
        openPage(alpha)
        assertFalse(has(MOVIES_FACTS_TAG))
        press(Key.DirectionDown)
        awaitOn(MOVIES_PLAY_TAG)
    }

    @Test
    fun onlyWhatIsToldShows() {
        answer.complete(MovieDetails(summary = null, duration = 45.minutes, year = null))
        show()
        openPage(alpha)
        compose.waitUntilExactlyOneExists(hasText("45 min"), 5_000)
        assertFalse(has(MOVIES_SUMMARY_TAG))
        press(Key.DirectionDown)
        awaitOn(MOVIES_PLAY_TAG)
    }

    @Test
    fun theMoviesBegunOpenTheSamePage() {
        begun = listOf(BegunMovie(beta, stopped))
        answer.complete(short)
        show()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("À reprendre"), 5_000)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        awaitOn(MOVIES_RESUME_TAG)
        compose.waitUntil(5_000) { has(MOVIES_FACTS_TAG) }
        assertEquals(listOf(beta.key), asked)
    }

    /** The page of the movie that was begun, its long summary being read. */
    private fun reading(movie: MovieEntry, fontScale: Float = 1f, language: String = "fr", inset: LiveInset? = null) {
        answer.complete(long)
        show(fontScale, language, inset)
        if (inset == null) openPage(movie) else awaitOn(MOVIES_RESUME_TAG)
        compose.waitUntil(5_000) { has(MOVIES_SUMMARY_TAG) }
        repeat(if (movie == beta) 3 else 2) { press(Key.DirectionDown) }
        assertTrue(reading().first > 0f)
    }

    /** Whoever only reads does not lose where the movie stopped. */
    @Test
    fun okWhileReadingPlaysNothingAndGivesTheResumeBack() {
        reading(beta)
        press(Key.DirectionCenter)
        assertEquals(emptyList<String>(), led)
        awaitOn(MOVIES_RESUME_TAG)
        assertEquals("back at its first word", 0f, reading().first, 0f)
        press(Key.DirectionCenter)
        assertEquals(listOf("play Beta 5025000"), led)
    }

    private fun help(): TextLayoutResult = mutableListOf<TextLayoutResult>().also { compose.onNode(hasTestTag(MOVIES_CARD_HELP_TAG)).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> get(it) } }.single()

    /** What OK does is not the same on a button and on the summary; Left and Back leave the page from both. */
    @Test
    fun theHelpSaysWhatTheKeysDoWhileReading() {
        reading(beta)
        assertEquals("OK : revenir aux boutons · Gauche ou Retour : revenir · Haut et bas : lire la suite", help().layoutInput.text.text)
        press(Key.DirectionCenter)
        assertEquals("OK : lire · Gauche ou Retour : revenir · Haut et bas : lire la suite", help().layoutInput.text.text)
        repeat(2) { press(Key.DirectionDown) }
        assertTrue(isOnTheSummary())
        press(Key.DirectionLeft)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Beta"), 5_000)
        assertEquals(emptyList<String>(), led)
    }

    /** At the density of a 1080p TV, where a line is measured a little longer. */
    private fun theHelpIsWholeOnOneLine(language: String) {
        reading(beta, fontScale = 2f, language)
        assertEquals("cut: ${help().layoutInput.text}", 1 to false, help().lineCount to help().isLineEllipsized(0))
    }

    @Test
    @Config(qualifiers = "fr-w960dp-h540dp-xhdpi")
    fun theHelpIsWholeInTheLargestTextsInEnglish() = theHelpIsWholeOnOneLine("en")

    @Test
    @Config(qualifiers = "fr-w960dp-h540dp-xhdpi")
    fun theHelpIsWholeInTheLargestTextsInFrench() = theHelpIsWholeOnOneLine("fr")

    @Test
    @Config(qualifiers = "fr-w960dp-h540dp-xhdpi")
    fun theHelpIsWholeInTheLargestTextsInGerman() = theHelpIsWholeOnOneLine("de")

    @Test
    @Config(qualifiers = "fr-w960dp-h540dp-xhdpi")
    fun theHelpIsWholeInTheLargestTextsInSpanish() = theHelpIsWholeOnOneLine("es")

    @Test
    @Config(qualifiers = "fr-w960dp-h540dp-xhdpi")
    fun theHelpIsWholeInTheLargestTextsInDutch() = theHelpIsWholeOnOneLine("nl")

    /** The page is narrower there, and its help goes under the window. */
    @Test
    @Config(qualifiers = "fr-w960dp-h540dp-xhdpi")
    fun theHelpIsWholeBesideAChannel() {
        reading(beta, fontScale = 2f, language = "de", inset = GUIDE_INSET)
        assertEquals(1 to false, help().lineCount to help().isLineEllipsized(0))
        assertTrue(boundsOf(MOVIES_CARD_HELP_TAG).top >= boundsOf(MOVIES_SUMMARY_TAG).bottom)
    }

    /** As a screen reader does it: what is under the remote says what it is and what OK does, and is not the start of the movie. */
    @Test
    fun aScreenReaderReadsTheSummaryAndItsActionPlaysNothing() {
        reading(beta)
        val node = compose.onNode(isFocused())
        val config = node.fetchSemanticsNode().config
        assertTrue(config[SemanticsProperties.Text].single().text.endsWith("dernier."))
        assertEquals("revenir aux boutons", config[SemanticsActions.OnClick].label)
        node.performSemanticsAction(SemanticsActions.OnClick)
        awaitOn(MOVIES_RESUME_TAG)
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun upPastTheFirstWordGivesTheResumeBackAndTheStartIsPlayedWhenChosen() {
        reading(beta)
        press(Key.DirectionUp)
        assertTrue(isOnTheSummary())
        press(Key.DirectionUp)
        awaitOn(MOVIES_RESUME_TAG)
        press(Key.DirectionDown)
        awaitOn(MOVIES_FROM_START_TAG)
        press(Key.DirectionCenter)
        assertEquals(listOf("play Beta 0"), led)
    }

    @Test
    fun okWhileReadingAMovieThatWasNotBegunGivesItsButtonBack() {
        reading(alpha)
        press(Key.DirectionCenter)
        awaitOn(MOVIES_PLAY_TAG)
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionCenter)
        assertEquals(listOf("play Alpha null"), led)
    }

    private fun isOnTheSummary() = compose.onAllNodes(isFocused() and hasText("dernier.", substring = true)).fetchSemanticsNodes().size == 1

    @Test
    fun aLongSummaryIsReadToItsLastWordFromTheOneButton() = readsToTheLastWord(alpha, MOVIES_PLAY_TAG)

    @Test
    fun aLongSummaryIsReadToItsLastWordFromTheLastButton() = readsToTheLastWord(beta, MOVIES_FROM_START_TAG)

    /** The least room there is: the largest texts, a title on several lines, a movie that was begun. */
    @Test
    fun aLongSummaryIsReadUnderALongTitleInTheLargestTexts() {
        all = listOf(alpha, beta.copy(name = "Beta " + "long ".repeat(40).trim()))
        readsToTheLastWord(all.last(), MOVIES_FROM_START_TAG, fontScale = 2f)
    }

    private fun readsToTheLastWord(movie: MovieEntry, button: String, fontScale: Float = 1f) {
        answer.complete(long)
        show(fontScale)
        compose.waitUntilExactlyOneExists(hasText(all.first().name), 5_000)
        press(Key.DirectionRight)
        repeat(all.indexOf(movie)) { press(Key.DirectionRight) }
        press(Key.DirectionCenter)
        val first = if (button == MOVIES_FROM_START_TAG) MOVIES_RESUME_TAG else MOVIES_PLAY_TAG
        awaitOn(first)
        compose.waitUntil(5_000) { has(MOVIES_SUMMARY_TAG) }
        if (first != button) {
            assertEquals("not read before the last button", 0f, reading().first, 0f)
            press(Key.DirectionDown)
            awaitOn(button)
        }
        val at = boundsOf(button)
        val room = boundsOf(MOVIES_SUMMARY_TAG)
        val (begin, end) = reading()
        assertEquals(0f, begin, 0f)
        assertTrue("the last word is beyond the room it has", end > 0f)
        assertTrue("it says so", exists("Haut et bas : lire la suite"))
        assertTrue("under the buttons, on the screen: $room", room.top >= at.bottom && room.bottom <= 490f && room.height > 0f)

        press(Key.DirectionDown)
        val step = reading().first
        assertTrue("a press reads a little on", step > 0f && step < end)
        assertEquals("whole lines: $room, $step", 0f, room.height % (step / 2), 0f)
        assertEquals("whole lines: $end, $step", 0f, end % (step / 2), 0f)
        repeat(60) { press(Key.DirectionDown) }
        assertEquals("to the last word", end, reading().first, 0f)
        assertTrue("on the summary, and no button", isOnTheSummary())

        press(Key.DirectionUp, millis = 6_000)
        assertEquals("and the first word is back", 0f, reading().first, 0f)
        awaitOn(first)
        if (first == button) assertEquals("the button did not move", at, boundsOf(button))
        assertEquals(emptyList<String>(), led)
    }
}
