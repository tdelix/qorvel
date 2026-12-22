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
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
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
    private val alpha = ReadMovie("11", "Alpha", "1", null, "mkv")
    private val beta = ReadMovie("12", "Beta", "1", null, "mp4")
    private val gamma = ReadMovie("21", "Gamma", "2", null, "mkv")
    private val all = listOf(alpha, beta, gamma)

    private var load: suspend () -> MoviesLoad = { MoviesLoad.LOADED }
    private var categories = listOf(action, drama)
    private val resumes = mutableMapOf(beta.key to MovieResume(5_025_000, 7_200_000, 1L))
    private val led = mutableListOf<String>()
    private var loads = 0

    /** False: the rail is over the screen. */
    private var hasRemote by mutableStateOf(true)

    private fun source() = MoviesSource(
        load = { loads++; load() },
        categories = { categories },
        inCategory = { key -> all.filter { it.categoryKey == key } },
        search = { text -> all.filter { it.name.contains(text, ignoreCase = true) } },
        resumeOf = { resumes[it.key] },
        player = MoviePlayerSource(
            engine = { FakePlaybackEngine() },
            itemOf = { _, _ -> error("no stream here") },
            keep = { _, _, _ -> },
            forget = {},
            resumeOf = { null },
            trackLanguages = emptyFlow(),
        ),
    )

    private fun show(fontScale: Float = 1f, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val place = MoviesPlace()
        activity.get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale), LocalLayoutDirection provides direction) {
                        MoviesScreen(source(), RenderLevel.STANDARD, place, onTop = { led += "top" }, hasRemote = hasRemote, onPlay = { movie, from -> led += "play ${movie.name} $from" })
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

    @Test
    fun theCatalogueIsWaitedForThenTheCategoriesShowOnTheFirstOne() {
        val answer = CompletableDeferred<MoviesLoad>()
        load = { answer.await() }
        show()
        awaitTag(MOVIES_LOADING_TAG)
        assertTrue(exists("Chargement des films…"))
        answer.complete(MoviesLoad.LOADED)
        await("Drame")
        assertEquals(1, loads)
        assertTrue(isOn("Action"))
    }

    @Test
    fun aFailureIsToldAndOkAsksAgain() {
        var answers = listOf(MoviesLoad.FAILED, MoviesLoad.LOADED)
        load = { answers.first().also { answers = answers.drop(1) } }
        show()
        awaitTag(MOVIES_FAILED_TAG)
        assertTrue(exists("Les films n’ont pas pu être chargés. Vérifiez la connexion, puis réessayez."))
        press(Key.DirectionCenter)
        await("Drame")
        assertEquals(2, loads)
    }

    @Test
    fun aSourceWithoutMoviesSaysSoAndLeftLeaves() {
        load = { MoviesLoad.UNSUPPORTED }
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

    @Test
    fun aCategoryListsItsMoviesAndOkOpensTheCardWithoutAResumeToPlay() {
        show()
        await("Drame")
        press(Key.DirectionCenter)
        awaitTag(MOVIES_LIST_TAG)
        await("Alpha")
        press(Key.DirectionCenter)
        awaitTag(MOVIES_PLAY_TAG)
        compose.onNodeWithTag(MOVIES_PLAY_TAG).assertExists()
        assertTrue(compose.onAllNodes(hasTestTag(MOVIES_RESUME_TAG)).fetchSemanticsNodes().isEmpty())
        press(Key.DirectionCenter)
        assertEquals(listOf("play Alpha 0"), led)
    }

    @Test
    fun aMovieThatStoppedOffersToResumeThereOrFromItsStart() {
        show()
        await("Drame")
        press(Key.DirectionCenter)
        await("Beta")
        press(Key.DirectionDown, Key.DirectionCenter)
        awaitTag(MOVIES_RESUME_TAG)
        assertTrue(exists("Reprendre à 1:23:45"))
        assertTrue(exists("Depuis le début"))
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_RESUME_TAG), 5_000)
        press(Key.DirectionCenter)
        assertEquals(listOf("play Beta 5025000"), led)
        press(Key.DirectionDown, Key.DirectionCenter)
        assertEquals("play Beta 0", led.last())
    }

    @Test
    fun leftGoesUpOneLevelAtATimeThenLeaves() {
        show()
        await("Drame")
        press(Key.DirectionCenter)
        await("Beta")
        press(Key.DirectionDown, Key.DirectionCenter)
        awaitTag(MOVIES_CARD_TAG)
        press(Key.DirectionLeft)
        awaitTag(MOVIES_LIST_TAG)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Beta"), 5_000)
        press(Key.DirectionLeft)
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(MOVIES_LIST_TAG)).fetchSemanticsNodes().isEmpty() }
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Action"), 5_000)
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionLeft)
        assertEquals(listOf("top"), led)
    }

    /** One press, one level, however long it is held. */
    @Test
    fun heldTheArrowGoesUpOneLevelAlone() {
        show()
        await("Drame")
        press(Key.DirectionCenter)
        await("Beta")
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
        await("Drame")
        press(Key.DirectionLeft)
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionRight)
        assertEquals(listOf("top"), led)
    }

    /** The remote is back where it was, on a category it only went by or on the search. */
    @Test
    fun theRailGivesTheScreenBackAsItWas() {
        show()
        await("Drame")
        press(Key.DirectionDown)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Drame"), 5_000)
        underTheRail()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Drame"), 5_000)
        press(Key.DirectionUp, Key.DirectionUp)
        press(Key.DirectionLeft)
        assertEquals("from the empty search too", listOf("top"), led)
        underTheRail()
        compose.onNode(isFocused()).performTextReplacement("amm")
        compose.onNode(isFocused()).performImeAction()
        await("Gamma")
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
        val answer = CompletableDeferred<MoviesLoad>()
        load = { answer.await() }
        hasRemote = false
        show()
        answer.complete(MoviesLoad.LOADED)
        await("Drame")
        assertTrue(!isOn("Action"))
        hasRemote = true
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Action"), 5_000)
    }

    @Test
    fun aSearchListsTheTitlesThatHoldTheTextAndSaysWhenNoneDoes() {
        show()
        await("Drame")
        press(Key.DirectionUp)
        compose.onNode(isFocused()).performTextReplacement("amm")
        compose.onNode(isFocused()).performImeAction()
        awaitTag(MOVIES_LIST_TAG)
        assertTrue(exists("Gamma"))
        assertTrue(!exists("Alpha"))
        assertTrue(exists("Résultats pour « amm »"))

        press(Key.DirectionLeft)
        await("Drame")
        press(Key.DirectionUp)
        compose.onNode(isFocused()).performTextReplacement("zzz")
        compose.onNode(isFocused()).performImeAction()
        await("Aucun film ne porte ce nom.")
    }

    @Test
    fun largeTextsStillShowTheCard() {
        show(fontScale = 2f)
        await("Drame")
        press(Key.DirectionCenter)
        await("Beta")
        press(Key.DirectionDown, Key.DirectionCenter)
        awaitTag(MOVIES_RESUME_TAG)
    }
}
