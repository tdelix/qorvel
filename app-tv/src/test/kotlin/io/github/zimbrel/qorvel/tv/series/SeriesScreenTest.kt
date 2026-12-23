package io.github.zimbrel.qorvel.tv.series

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.movies.CatalogueState
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.MoviesLoad
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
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

/** From the wall of the series to an episode that plays and back, with the remote, over a fictive catalogue. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class SeriesScreenTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val sample = SampleSeries(MoviePosters({ FakeLogoLoader() }, { null }))
    private val told = mutableListOf<String>()
    private lateinit var activity: ActivityController<ComponentActivity>

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr) {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val source = sample.source()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        SeriesHost(source, RenderLevel.STANDARD, remember { MoviesPlace() }, onTop = { told += "top" }, onSearch = { told += "search" }, onPlaying = { told += if (it) "plays" else "stopped" })
                    }
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    private fun press(key: Key, millis: Long = 50) = press(listOf(key), millis)

    private fun press(keys: List<Key>, millis: Long = 50) = keys.forEach { key ->
        compose.onNode(isFocused()).performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) = compose.waitUntilExactlyOneExists(hasText(text), 5_000)

    private fun help() = compose.onAllNodes(hasText("Retour", substring = true)).fetchSemanticsNodes().single().config[SemanticsProperties.Text].joinToString("").replace('\u00a0', ' ').replace('\u202f', ' ')

    private fun awaitTag(tag: String) = compose.waitUntil(5_000) { has(tag) }

    private fun awaitOn(text: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(text), 5_000)

    /** The page of Alpha, from its poster. */
    private fun openAlpha(direction: LayoutDirection = LayoutDirection.Ltr) {
        show(direction)
        awaitOn("Drames")
        press(Key.DirectionCenter)
        awaitOn("Alpha")
        press(Key.DirectionCenter)
        awaitTag(SERIES_CARD_TAG)
    }

    @Test
    fun theWallIsThatOfTheMoviesAndSpeaksOfSeries() {
        sample.begun = listOf(BegunMovie(sample.alpha, MovieResume(1_200_000, 2_400_000, 2)), BegunMovie(sample.beta, MovieResume(0, null, 1)))
        show()
        awaitOn("À reprendre")
        assertTrue(exists("Droite ou OK : séries · Gauche ou Retour : menu"))
        press(Key.DirectionUp)
        awaitOn("Rechercher")
        assertTrue(exists("OK : rechercher · Droite : séries · Gauche ou Retour : menu"))
        press(Key.DirectionCenter)
        assertEquals(listOf("search"), told)
        press(Key.DirectionDown)
        awaitOn("À reprendre")
        // Without the label of the provider; what was seen to its end is there, with nothing to say of it.
        fun said(name: String) = compose.onNode(hasText(name) and !hasTestTag("movies-name")).fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.StateDescription) { null }
        await("Alpha")
        assertEquals("dernier épisode arrêté à 20:00", said("Alpha"))
        assertEquals(null, said("Beta"))
        press(Key.DirectionDown)
        await("2 séries")
        press(Key.DirectionDown)
        await("Aucune série dans cette catégorie.")
        assertEquals("no episode before a series is opened", 0, sample.asks)
    }

    @Test
    fun aSourceWithoutSeriesSaysSo() {
        sample.catalogue = CatalogueState(MoviesHeld.Nothing, MoviesLoad.UNSUPPORTED)
        show()
        await("Cette source n’a pas de séries. Seules les sources Xtream en ont.")
    }

    @Test
    fun aSeriesOpensOnItsFirstEpisodeAndItsSeasonsShowTheirs() {
        openAlpha()
        awaitOn("1. Le départ")
        assertEquals(1, sample.asks)
        // The place of an episode is not said twice; one without a title has its number.
        assertTrue(exists("Épisode 2"))
        assertTrue(exists("42:00"))
        assertTrue(exists("OK : lire · Retour : revenir"))
        press(Key.DirectionLeft)
        awaitOn("Saison 1")
        press(Key.DirectionDown)
        awaitOn("Saison 2")
        await("1. Le retour")
        assertFalse(exists("1. Le départ"))
        press(Key.DirectionDown)
        awaitOn("Épisodes spéciaux")
        press(Key.DirectionRight)
        awaitOn("1. Les coulisses")
        // At the end of the list, the arrows lead nowhere.
        press(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionUp))
        awaitOn("1. Les coulisses")
        press(Key.DirectionLeft)
        awaitOn("Épisodes spéciaux")
        press(Key.DirectionLeft)
        awaitOn("Alpha")
        assertEquals(1, sample.asks)
    }

    /** Held, the arrow stops at the season; Back leaves the page from wherever the remote is. */
    @Test
    fun aHeldArrowDoesNotLeaveThePageAndBackDoes() {
        openAlpha()
        awaitOn("1. Le départ")
        press(Key.DirectionLeft, millis = 1_500)
        awaitOn("Saison 1")
        press(Key.DirectionRight)
        awaitOn("1. Le départ")
        back()
        awaitOn("Alpha")
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun rightToLeftTheArrowsAreSwapped() {
        openAlpha(LayoutDirection.Rtl)
        awaitOn("1. Le départ")
        press(Key.DirectionRight)
        awaitOn("Saison 1")
        press(Key.DirectionLeft)
        awaitOn("1. Le départ")
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        awaitOn("Alpha")
    }

    @Test
    fun itOpensOnTheEpisodeWatchedLastWhichPlaysFromWhereItStopped() {
        sample.last = "202"
        sample.resumes.value = mapOf("202" to MovieResume(1_500_000, 4_020_000, 1))
        openAlpha()
        awaitOn("2. La fin")
        assertTrue(exists("Arrêté à 25:00"))
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.isNotEmpty() }
        assertEquals(listOf("11 202 mp4 1500000"), sample.played)
        assertEquals(listOf("plays"), told)
    }

    @Test
    fun noEpisodeIsToPlayBeforeWhereItStoppedIsRead() {
        val read = MutableSharedFlow<Map<String, MovieResume>>(replay = 1)
        sample.last = "202"
        sample.slowResumes = read
        openAlpha()
        awaitTag(SERIES_LOADING_TAG)
        press(Key.DirectionCenter)
        assertFalse(has(SERIES_EPISODES_TAG))
        assertEquals(emptyList<String>(), sample.played)
        assertTrue(read.tryEmit(mapOf("202" to MovieResume(1_500_000, 4_020_000, 1))))
        awaitOn("2. La fin")
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.isNotEmpty() }
        assertEquals(listOf("11 202 mp4 1500000"), sample.played)
    }

    /** No other episode starts: the page is there again, on the one that played. */
    @Test
    fun theEndOfAnEpisodeLeadsBackToIt() {
        openAlpha()
        awaitOn("1. Le départ")
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.engine.state.value == PlaybackState.Playing }
        await("Alpha · S1 E3 · La nuit la plus longue du monde entier et des environs")
        compose.runOnIdle { sample.engine.stop() }
        awaitOn("3. La nuit la plus longue du monde entier et des environs")
        assertEquals(listOf("11 103 mkv 0"), sample.played)
        assertEquals(listOf("plays", "stopped"), told)
        // Another series is not concerned.
        back()
        awaitOn("Alpha")
    }

    @Test
    fun episodesThatFailSaySoAndOnlyTheViewerAsksAgain() {
        sample.answers += flowOf(SeriesEpisodes.Known(null, isReading = false, hasFailed = true))
        sample.answers += flowOf(SeriesEpisodes.Known(sample.episodes, isReading = false))
        openAlpha()
        awaitTag(SERIES_FAILED_TAG)
        assertTrue(exists("Les épisodes n’ont pas pu être chargés. Réessayez maintenant, ou dans quelques minutes."))
        awaitOn("Réessayer")
        compose.mainClock.advanceTimeBy(600_000)
        compose.waitForIdle()
        // Neither with the time nor as the app comes back in front.
        compose.runOnIdle { activity.pause().stop() }
        compose.runOnIdle { activity.restart().resume() }
        compose.waitForIdle()
        assertEquals(1, sample.asks)
        press(Key.DirectionCenter)
        awaitOn("1. Le départ")
        assertEquals(2, sample.asks)
        assertEquals(1, sample.insisted)
    }

    /** The key was for once: what it asked for, cut as the app went behind, is not insisted on by itself. */
    @Test
    fun theAppThatComesBackInFrontDoesNotInsist() {
        val failed = SeriesEpisodes.Known(null, isReading = false, hasFailed = true)
        sample.answers += listOf(flowOf(failed), MutableStateFlow(SeriesEpisodes.Known(null, isReading = true)), flowOf(failed))
        openAlpha()
        awaitOn("Réessayer")
        press(Key.DirectionCenter)
        awaitTag(SERIES_LOADING_TAG)
        assertEquals(listOf(2, 1), listOf(sample.asks, sample.insisted))
        compose.runOnIdle { activity.pause().stop() }
        compose.runOnIdle { activity.restart().resume() }
        awaitOn("Réessayer")
        assertEquals(listOf(3, 1), listOf(sample.asks, sample.insisted))
        press(Key.DirectionCenter)
        awaitOn("Réessayer")
        assertEquals(listOf(4, 2), listOf(sample.asks, sample.insisted))
    }

    /** The help tells of OK only where it does something, and then what. */
    @Test
    fun theHelpSaysWhatOkDoes() {
        val known = MutableStateFlow(SeriesEpisodes.Known(null, isReading = true))
        sample.answers += known
        openAlpha()
        awaitTag(SERIES_LOADING_TAG)
        for ((state, tag, help) in listOf(
            Triple(SeriesEpisodes.Known(null, isReading = false, hasFailed = true), SERIES_FAILED_TAG, "OK : réessayer · Retour : revenir"),
            Triple(SeriesEpisodes.Known(null, isReading = false, hasFailed = true, mustWait = true), SERIES_WAIT_TAG, "Retour : revenir"),
            Triple(SeriesEpisodes.Known(emptyList(), isReading = false), SERIES_NONE_TAG, "Retour : revenir"),
            Triple(SeriesEpisodes.Known(null, isReading = true), SERIES_LOADING_TAG, "Retour : revenir"),
            Triple(SeriesEpisodes.Known(sample.episodes, isReading = false), SERIES_EPISODES_TAG, "OK : lire · Retour : revenir"),
        )) {
            known.value = state
            awaitTag(tag)
            compose.waitForIdle()
            assertEquals(tag, help, help())
        }
        // On a season it leads to its episodes, and plays nothing.
        awaitOn("1. Le départ")
        press(Key.DirectionLeft)
        awaitOn("Saison 1")
        assertEquals("Droite ou OK : épisodes · Gauche ou Retour : revenir", help())
        press(Key.DirectionCenter)
        awaitOn("1. Le départ")
        assertEquals("OK : lire · Retour : revenir", help())
        assertEquals(emptyList<String>(), sample.played)
    }

    /** Asked for once more in vain: there is nothing left to press but Back. */
    @Test
    fun episodesThatFailTwiceAreToWait() {
        sample.answers += flowOf(SeriesEpisodes.Known(null, isReading = false, hasFailed = true))
        sample.answers += flowOf(SeriesEpisodes.Known(null, isReading = false, hasFailed = true, mustWait = true))
        openAlpha()
        awaitOn("Réessayer")
        press(Key.DirectionCenter)
        awaitTag(SERIES_WAIT_TAG)
        assertTrue(exists("Les épisodes n’ont pas pu être chargés. Réessayez dans quelques minutes."))
        assertFalse(exists("Réessayer"))
        press(Key.DirectionLeft)
        awaitOn("Alpha")
    }

    @Test
    fun theFailureIsLeftAsThePageIs() {
        sample.answers += flowOf(SeriesEpisodes.Known(null, isReading = false, hasFailed = true))
        openAlpha()
        awaitOn("Réessayer")
        press(Key.DirectionLeft)
        awaitOn("Alpha")
    }

    @Test
    fun theWaitIsSaidAndCanBeLeft() {
        val known = MutableStateFlow(SeriesEpisodes.Known(null, isReading = true))
        sample.answers += known
        openAlpha()
        awaitTag(SERIES_LOADING_TAG)
        await("Chargement des épisodes…")
        press(Key.DirectionLeft)
        awaitOn("Alpha")
        press(Key.DirectionCenter)
        awaitTag(SERIES_LOADING_TAG)
        known.value = SeriesEpisodes.Known(sample.episodes, isReading = false)
        awaitOn("1. Le départ")
    }

    @Test
    fun aSeriesWithoutEpisodesSaysSo() {
        sample.episodes = emptyList()
        openAlpha()
        awaitTag(SERIES_NONE_TAG)
        assertTrue(exists("Cette série n’a aucun épisode."))
    }

    /** What is kept shows while the provider is asked again; the remote stays on its episode when the new list comes. */
    @Test
    fun aListReadAgainLeavesTheRemoteWhereItIs() {
        val known = MutableStateFlow(SeriesEpisodes.Known(sample.episodes, isReading = true))
        sample.answers += known
        openAlpha()
        awaitOn("1. Le départ")
        press(Key.DirectionDown)
        awaitOn("Épisode 2")
        known.value = SeriesEpisodes.Known(sample.episodes.filter { it.key != "101" }, isReading = false)
        compose.waitUntil(5_000) { !exists("1. Le départ") }
        awaitOn("Épisode 2")
        assertFalse(has(SERIES_STALE_TAG))
        // The one under the remote is gone: it goes to the first one left.
        known.value = SeriesEpisodes.Known(sample.episodes.filter { it.key == "103" || it.season == 2 }, isReading = false)
        awaitOn("3. La nuit la plus longue du monde entier et des environs")
        known.value = SeriesEpisodes.Known(sample.episodes, isReading = false, hasFailed = true)
        awaitTag(SERIES_STALE_TAG)
        awaitOn("3. La nuit la plus longue du monde entier et des environs")
    }

    /** One far down a long season is in sight, with the remote on it. */
    @Test
    fun itOpensFarDownALongSeason() {
        sample.episodes = (1..60).map { sample.episodes[1].copy(key = "e$it", number = it, title = "Titre $it") }
        sample.last = "e47"
        openAlpha()
        awaitOn("47. Titre 47")
        press(Key.DirectionLeft)
        awaitOn("Saison 1")
        press(Key.DirectionRight)
        awaitOn("47. Titre 47")
    }
}
