package io.github.zimbrel.qorvel.tv.series

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.movies.CatalogueState
import io.github.zimbrel.qorvel.tv.movies.MOVIES_CARD_HELP_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_FACTS_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_SUMMARY_TAG
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.MoviesLoad
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.movies.SampleSorting
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Duration.Companion.milliseconds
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
import org.robolectric.annotation.GraphicsMode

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
    private var language = "fr"
    private var fontScale = 1f
    private lateinit var activity: ActivityController<ComponentActivity>

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr) {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val source = sample.source()
        activity.get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        SeriesHost(source, RenderLevel.STANDARD, remember { MoviesPlace() }, onTop = { told += "top" }, onPlaying = { told += if (it) "plays" else "stopped" })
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

    /** The card of Alpha, from its poster. */
    private fun openAlpha(direction: LayoutDirection = LayoutDirection.Ltr) {
        show(direction)
        awaitOn("Drames")
        press(Key.DirectionCenter)
        awaitOn("Alpha")
        press(Key.DirectionCenter)
        awaitTag(SERIES_CARD_TAG)
    }

    /** The episodes of Alpha, from its card. */
    private fun openEpisodes(direction: LayoutDirection = LayoutDirection.Ltr) {
        openAlpha(direction)
        compose.waitUntil(5_000) { has(SERIES_LIST_TAG) }
        toTheEpisodes()
    }

    /** From the first button, or that of the episodes when it is alone. */
    private fun toTheEpisodes() {
        compose.waitUntil(5_000) { compose.onAllNodes(isFocused() and (hasTestTag(SERIES_PLAY_TAG) or hasTestTag(SERIES_LIST_TAG))).fetchSemanticsNodes().size == 1 }
        if (has(SERIES_PLAY_TAG)) press(Key.DirectionDown)
        awaitOn("Épisodes")
        press(Key.DirectionCenter)
        awaitTag(SERIES_PAGE_TAG)
    }

    @Test
    fun theWallIsThatOfTheMoviesAndSpeaksOfSeries() {
        sample.begun = listOf(BegunMovie(sample.alpha, MovieResume(1_200_000, 2_400_000, 2)), BegunMovie(sample.beta, MovieResume(0, null, 1)))
        show()
        awaitOn("À reprendre")
        assertTrue(exists("Droite ou OK : séries · Gauche ou Retour : menu principal"))
        press(Key.DirectionUp)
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

    /** A series is not added once and for all: what its date is of is told, where the others tell their way. */
    @Test
    fun whatTheLatestSeriesAreIsTold() {
        sample.sorts = SampleSorting()
        show()
        awaitOn("Drames")
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(isFocused() and !hasText("Drames"), 5_000)
        press(Key.DirectionUp)
        awaitOn("Trier : Ajout récent")
        press(Key.DirectionCenter)
        fun line() = compose.onNode(hasTestTag(MENU_CURSOR_TAG)).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(listOf("Ajout récent", "En cours, dernier épisode ou mise à jour"), line())
        press(Key.DirectionDown)
        assertEquals(listOf("Nom", "de A à Z"), line())
        press(Key.DirectionCenter)
        awaitOn("Trier : Nom, de A à Z")
        press(Key.DirectionCenter)
        press(Key.DirectionUp)
        assertEquals(listOf("Ajout récent", "dernier épisode ou mise à jour"), line())
    }

    @Test
    fun aSourceWithoutSeriesSaysSo() {
        sample.catalogue = CatalogueState(MoviesHeld.Nothing, MoviesLoad.UNSUPPORTED)
        show()
        await("Cette source n’a pas de séries. Seules les sources Xtream en ont.")
    }

    @Test
    fun aCatalogueThatWaitsForAStreamToCloseSaysSo() {
        sample.catalogue = CatalogueState(MoviesHeld.Nothing, end = null, isHeldBack = true)
        show()
        await("Chargement impossible pour l’instant : la lecture précédente se ferme encore.")
    }

    // ---- the card: the episode to go on with, the episodes, and what is told of the series ----

    private val long = (1..60).joinToString(" ") { "Phrase fictive numéro $it." } + " Le dernier."

    private fun summary() = compose.onAllNodes(hasTestTag(MOVIES_SUMMARY_TAG), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString("")

    private fun awaitSummary(text: String?) = compose.waitUntil("$text, not ${summary()}", 5_000) { summary() == text }

    /** Never begun, it does not speak of resuming: its first episode plays from its start. */
    @Test
    fun aSeriesNeverBegunPlaysItsFirstEpisodeFromItsCard() {
        sample.summaries = mapOf("11" to "Une série fictive.")
        openAlpha()
        awaitOn("Lire S1 E1")
        awaitSummary("Une série fictive.")
        assertTrue(exists("2 saisons · 6 épisodes · Drames"))
        assertFalse(compose.onAllNodes(hasText("Reprendre", substring = true)).fetchSemanticsNodes().isNotEmpty())
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.isNotEmpty() }
        assertEquals(listOf("11 101 mkv 0"), sample.played)
    }

    /** One press from the card, and it is back on it, where that episode is now. */
    @Test
    fun theEpisodeBegunIsResumedAtOnceAndLeadsBackToTheCard() {
        sample.last = "102"
        sample.resumes.value = mapOf("102" to MovieResume(1_200_000, 2_400_000, 1))
        openAlpha()
        awaitOn("Reprendre S1 E2 à 20:00")
        playTo(1_500_000, 2_400_000)
        back()
        awaitOn("Reprendre S1 E2 à 25:00")
        assertEquals(listOf("11 102 mkv 1200000"), sample.played)
        assertFalse(has(SERIES_PAGE_TAG))
        back()
        awaitOn("Alpha")
    }

    private fun stopped(positionMs: Long, at: Long, on: String?) = MovieResume(positionMs, 2_400_000, at, on)

    /** Another device goes on with the series while its card shows: what the button says changes, never where the remote is. */
    @Test
    fun theRemoteStaysOnItsButtonAsAnotherDeviceGoesOnWithTheSeries() {
        openAlpha()
        awaitOn("Lire S1 E1")
        sample.last = "102"
        sample.resumes.value = mapOf("102" to stopped(760_000, 1, "Salon"))
        awaitOn("Reprendre S1 E2 à 12:40 (Salon)")
        press(Key.DirectionDown)
        awaitOn("Épisodes")
        sample.last = "103"
        sample.resumes.value = mapOf("103" to stopped(60_000, 3, "Salon"))
        await("Reprendre S1 E3 à 1:00 (Salon)")
        awaitOn("Épisodes")
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.isNotEmpty() }
        assertEquals(listOf("11 103 mkv 60000"), sample.played)
    }

    /** Heard of once the series had gone on here: the remote stays where it is, and that episode is one press away. */
    @Test
    fun theEpisodeAnotherDeviceWasHeardOfTooLateIsOneMoreButton() {
        sample.last = "102"
        sample.resumes.value = mapOf("102" to stopped(300_000, 5, null))
        openAlpha()
        awaitOn("Reprendre S1 E2 à 5:00")
        sample.missed.value = MissedEpisode("103", stopped(60_000, 3, "Salon"))
        await("Reprendre S1 E3 à 1:00 (Salon)")
        awaitOn("Reprendre S1 E2 à 5:00")
        press(Key.DirectionDown)
        awaitOn("Reprendre S1 E3 à 1:00 (Salon)")
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.isNotEmpty() }
        assertEquals(listOf("11 103 mkv 60000"), sample.played)
    }

    /** The button of that episode goes, and the remote is not lost with it. */
    @Test
    fun theRemoteComesBackToTheFirstButtonAsThatOneGoes() {
        sample.last = "102"
        sample.resumes.value = mapOf("102" to stopped(300_000, 5, null))
        sample.missed.value = MissedEpisode("103", stopped(60_000, 3, "Salon"))
        openAlpha()
        awaitOn("Reprendre S1 E2 à 5:00")
        await("Reprendre S1 E3 à 1:00 (Salon)")
        press(Key.DirectionDown)
        awaitOn("Reprendre S1 E3 à 1:00 (Salon)")
        sample.missed.value = null
        awaitOn("Reprendre S1 E2 à 5:00")
        // Elsewhere, the remote stays.
        sample.missed.value = MissedEpisode("103", stopped(60_000, 3, "Salon"))
        await("Reprendre S1 E3 à 1:00 (Salon)")
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        awaitOn("Épisodes")
        sample.missed.value = null
        compose.waitUntil(5_000) { !has(SERIES_MISSED_TAG) }
        awaitOn("Épisodes")
    }

    @Test
    fun theRemoteStaysOnTheButtonOfAnEpisodeWithoutANumber() {
        sample.episodes = listOf(EpisodeEntry("1", 1, 1, "Le départ", 2_400_000, "mkv"), EpisodeEntry("2", 1, null, "Hors série", 2_400_000, "mkv"))
        openAlpha()
        awaitOn("Lire S1 E1")
        sample.last = "2"
        sample.resumes.value = mapOf("2" to stopped(760_000, 1, "Salon"))
        compose.waitUntil(5_000) { isOnPlay("Reprendre Hors série à 12:40 (Salon)") }
        sample.last = "1"
        sample.resumes.value = mapOf("1" to stopped(760_000, 2, null))
        awaitOn("Reprendre S1 E1 à 12:40")
    }

    private fun isOnPlay(said: String) = compose.onAllNodes(isFocused() and hasTestTag(SERIES_PLAY_TAG)).fetchSemanticsNodes().singleOrNull()
        ?.config?.getOrElseNullable(SemanticsProperties.ContentDescription) { null }?.joinToString("") == said

    /** The last episode is seen to its end elsewhere: the button under the remote goes, and does not take the remote back as it returns. */
    @Test
    fun theRemoteGoesToTheEpisodesOnceTheSeriesIsOverElsewhere() {
        openAlpha()
        awaitOn("Lire S1 E1")
        sample.last = "202"
        sample.seen.value = setOf("202")
        awaitOn("Épisodes")
        assertFalse(has(SERIES_PLAY_TAG))
        sample.last = "101"
        sample.resumes.value = mapOf("101" to stopped(760_000, 1, "Salon"))
        await("Reprendre S1 E1 à 12:40 (Salon)")
        awaitOn("Épisodes")
    }

    @Test
    fun theRemoteStaysOnItsEpisodeAsAnotherDeviceSeesOne() {
        openEpisodes()
        awaitOn("Le départ")
        press(Key.DirectionDown)
        awaitOn("Épisode 2")
        sample.last = "101"
        sample.seen.value = setOf("101")
        compose.waitUntil(5_000) { exists("À regarder") }
        compose.waitForIdle()
        awaitOn("Épisode 2")
    }

    /** Whichever of its episodes another device may be playing: it is one account. */
    @Test
    fun anEpisodeWaitsForTheViewerWhileAnotherDeviceMayPlayTheSeries() {
        sample.elsewhere = stopped(760_000, 5, "Salon")
        openAlpha()
        awaitOn("Lire S1 E1")
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(hasText("« Salon » lisait ceci", substring = true), 5_000)
        assertEquals(emptyList<String>(), sample.played)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.isNotEmpty() }
        assertEquals(listOf("11 101 mkv 0"), sample.played)
    }

    /** Seen to its end from the card, the one after it is what the card proposes next. */
    @Test
    fun theOneThatFollowsTheLastOneSeenIsProposedByTheCard() {
        openAlpha()
        awaitOn("Lire S1 E1")
        playTo(2_500_000, 2_520_000)
        back()
        awaitOn("Lire S1 E2")
    }

    /** The remote comes back on the button it went by, by Back and by the arrow. */
    @Test
    fun theEpisodesLeadBackToTheirButton() {
        openEpisodes()
        awaitOn("Le départ")
        assertFalse(has(SERIES_CARD_TAG))
        back()
        awaitOn("Épisodes")
        press(Key.DirectionUp)
        awaitOn("Lire S1 E1")
        toTheEpisodes()
        awaitOn("Le départ")
        press(listOf(Key.DirectionLeft, Key.DirectionLeft))
        awaitOn("Épisodes")
        assertEquals(1, sample.asks)
        // Opened again, the series is on what it goes on with.
        back()
        awaitOn("Alpha")
        press(Key.DirectionCenter)
        awaitOn("Lire S1 E1")
    }

    /** Pressed at once, before the remote is on the episodes: it leaves them, and not the series with them. */
    @Test
    fun backAsTheEpisodesOpenLeadsToTheCard() {
        openAlpha()
        awaitOn("Lire S1 E1")
        press(Key.DirectionDown)
        awaitOn("Épisodes")
        compose.mainClock.autoAdvance = false
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
        var frames = 0
        while (!has(SERIES_PAGE_TAG)) {
            assertTrue("no episodes", frames++ < 100)
            compose.mainClock.advanceTimeByFrame()
        }
        compose.runOnUiThread { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        awaitOn("Épisodes")
    }

    /** An episode that was chosen among the others leads back there, then to the card. */
    @Test
    fun anEpisodePlayedFromTheListLeadsBackToTheList() {
        openEpisodes()
        awaitOn("Le départ")
        press(Key.DirectionDown)
        awaitOn("Épisode 2")
        playTo(600_000, 2_400_000)
        back()
        awaitOn("Épisode 2")
        back()
        awaitOn("Épisodes")
        assertTrue(exists("Reprendre S1 E2 à 10:00"))
    }

    @Test
    fun aSeriesThatIsOverSaysSoAndLeadsToItsEpisodes() {
        sample.last = "202"
        sample.seen.value = setOf("202")
        sample.summaries = mapOf("11" to "Une série fictive.")
        openAlpha()
        awaitOn("Épisodes")
        assertTrue(exists("Dernier épisode vu"))
        assertFalse(has(SERIES_PLAY_TAG))
        awaitSummary("Une série fictive.")
        toTheEpisodes()
        awaitOn("La fin")
    }

    @Test
    fun withoutASummaryTheCardHasNoRoomForIt() {
        openAlpha()
        awaitOn("Lire S1 E1")
        assertFalse(has(MOVIES_FACTS_TAG))
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        awaitOn("Épisodes")
    }

    /** What the catalogue tells shows before the episodes are there, and gives way to what comes with them, without the buttons moving. */
    @Test
    fun theSummaryIsThereAtOnceAndLongerWithTheEpisodes() {
        val known = MutableStateFlow(SeriesEpisodes.Known(null, isReading = true))
        sample.answers += known
        sample.summaries = mapOf("11" to "Courte.")
        openAlpha()
        awaitSummary("Courte.")
        val top = compose.onNode(hasTestTag(MOVIES_SUMMARY_TAG)).fetchSemanticsNode().boundsInRoot.top
        sample.summaries = mapOf("11" to "Courte, puis plus longue.")
        known.value = SeriesEpisodes.Known(sample.episodes, isReading = false)
        awaitSummary("Courte, puis plus longue.")
        awaitOn("Lire S1 E1")
        assertEquals(top, compose.onNode(hasTestTag(MOVIES_SUMMARY_TAG)).fetchSemanticsNode().boundsInRoot.top, 0.5f)
    }

    /** In the place of the episodes, while there is none to show; gone with the wait. */
    @Test
    fun episodesThatWaitForAStreamToCloseSaySo() {
        val said = "Chargement impossible pour l’instant : la lecture précédente se ferme encore."
        val known = MutableStateFlow(SeriesEpisodes.Known(null, isReading = true, isHeldBack = true))
        sample.answers += known
        openAlpha()
        await(said)
        known.value = SeriesEpisodes.Known(null, isReading = true)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(said)).fetchSemanticsNodes().isEmpty() }
        known.value = SeriesEpisodes.Known(sample.episodes, isReading = false)
        awaitOn("Lire S1 E1")
    }

    /** It is there too when the episodes cannot be had, and the remote is on what can be done. */
    @Test
    fun theSummaryStaysWhenTheEpisodesFail() {
        sample.answers += flowOf(SeriesEpisodes.Known(null, isReading = false, hasFailed = true))
        sample.summaries = mapOf("11" to "Courte.")
        openAlpha()
        awaitOn("Réessayer")
        awaitSummary("Courte.")
    }

    /** What becomes of the episodes meanwhile does not take the remote away from what it reads, nor bring that back to its start. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theSummaryIsReadOnWhateverBecomesOfTheEpisodes() {
        val known = MutableStateFlow(SeriesEpisodes.Known(null, isReading = true))
        sample.answers += known
        sample.summaries = mapOf("11" to long)
        fontScale = 2f
        openAlpha()
        awaitSummary(long)
        fun readTo() = compose.onNode(hasTestTag(MOVIES_SUMMARY_TAG), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        press(Key.DirectionDown)
        compose.waitUntil(5_000) { readTo() > 0f }
        val place = readTo()
        for ((state, tag) in listOf(
            SeriesEpisodes.Known(null, isReading = false, hasFailed = true) to SERIES_FAILED_TAG,
            SeriesEpisodes.Known(null, isReading = false, hasFailed = true, mustWait = true) to SERIES_WAIT_TAG,
            SeriesEpisodes.Known(emptyList(), isReading = false) to SERIES_NONE_TAG,
            SeriesEpisodes.Known(null, isReading = false, hasFailed = true) to SERIES_FAILED_TAG,
        )) {
            known.value = state
            awaitTag(tag)
            compose.waitForIdle()
            assertEquals(tag, place, readTo(), 0f)
            assertTrue(tag, compose.onAllNodes(isFocused() and hasText("dernier.", substring = true)).fetchSemanticsNodes().size == 1)
        }
        // Left, it gives the remote to what can be done.
        press(Key.DirectionCenter)
        awaitOn("Réessayer")
    }

    /** The end of its name goes, never where it stopped, in the largest texts of the languages that say it otherwise. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun aLongNameLeavesTheTimeOfItsEpisodeWhole() {
        sample.episodes = listOf(sample.episodes[1].copy(key = "n1", number = null, title = "La nuit la plus longue du monde entier et des environs, quand plus personne ne l’attendait"))
        sample.last = "n1"
        sample.resumes.value = mapOf("n1" to MovieResume(4_845_000, 7_200_000, 1))
        for ((spoken, scale) in listOf("fr" to 1f, "fr" to 2f, "de" to 2f, "nl" to 2f)) {
            language = spoken
            fontScale = scale
            openAlpha()
            awaitOnTag(SERIES_PLAY_TAG)
            val inButton = hasAnyAncestor(hasTestTag(SERIES_PLAY_TAG))
            val time = layoutOf(inButton and hasText("1:20:45", substring = true))
            assertFalse("$spoken, $scale: ${time.layoutInput.text}", time.isLineEllipsized(0) || time.hasVisualOverflow)
            val name = layoutOf(inButton and hasText("La nuit", substring = true))
            assertTrue("$spoken, $scale: the name is whole", name.isLineEllipsized(0))
            activity.pause().stop().destroy()
        }
    }

    /** Down past the buttons reads it to its last word, in the largest German texts too; OK gives the first button back and plays nothing. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun aLongSummaryIsReadToItsLastWordInTheLargestTexts() {
        sample.summaries = mapOf("11" to long)
        sample.last = "102"
        sample.resumes.value = mapOf("102" to MovieResume(1_200_000, 2_400_000, 1))
        language = "de"
        fontScale = 2f
        openAlpha()
        awaitOnTag(SERIES_PLAY_TAG)
        awaitSummary(long)
        listOf(SERIES_PLAY_TAG, SERIES_LIST_TAG).forEach { tag ->
            val label = layoutOf(hasText("", substring = true) and hasAnyAncestor(hasTestTag(tag)))
            assertFalse("cut: ${label.layoutInput.text}", label.isLineEllipsized(label.lineCount - 1))
        }
        press(Key.DirectionDown)
        awaitOnTag(SERIES_LIST_TAG)
        press(Key.DirectionDown)
        compose.waitUntil(5_000) { compose.onAllNodes(isFocused() and hasText("dernier.", substring = true)).fetchSemanticsNodes().size == 1 }
        val help = layoutOf(hasTestTag(MOVIES_CARD_HELP_TAG))
        assertEquals("cut: ${help.layoutInput.text}", 1 to false, help.lineCount to help.isLineEllipsized(0))
        fun range() = compose.onNode(hasTestTag(MOVIES_SUMMARY_TAG), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        repeat(200) { if (range().value() < range().maxValue()) press(Key.DirectionDown) }
        assertEquals("not to its last word", range().maxValue(), range().value(), 0f)
        press(Key.DirectionCenter)
        awaitOnTag(SERIES_PLAY_TAG)
        assertEquals(emptyList<String>(), sample.played)
    }

    private fun awaitOnTag(tag: String) = compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(tag), 5_000)

    private fun layoutOf(matcher: SemanticsMatcher): TextLayoutResult =
        mutableListOf<TextLayoutResult>().also { compose.onNode(matcher, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }.single()

    // ---- the episodes ----

    @Test
    fun aSeriesOpensOnItsFirstEpisodeAndItsSeasonsShowTheirs() {
        openEpisodes()
        awaitOn("Le départ")
        assertEquals(1, sample.asks)
        // The place of an episode is not said twice; one without a title has its number.
        assertTrue(exists("Épisode 2"))
        assertTrue(exists("42 min"))
        assertTrue(exists("OK : lire · Gauche : saisons · Retour : revenir"))
        press(Key.DirectionLeft)
        awaitOn("Saison 1")
        press(Key.DirectionDown)
        awaitOn("Saison 2")
        await("Le retour")
        assertFalse(exists("Le départ"))
        press(Key.DirectionDown)
        awaitOn("Épisodes spéciaux")
        press(Key.DirectionRight)
        awaitOn("Les coulisses")
        // At the end of the list, the arrows lead nowhere.
        press(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionUp))
        awaitOn("Les coulisses")
        press(Key.DirectionLeft)
        awaitOn("Épisodes spéciaux")
        press(Key.DirectionLeft)
        awaitOn("Épisodes")
        press(Key.DirectionLeft)
        awaitOn("Alpha")
        assertEquals(1, sample.asks)
    }

    /** Held, the arrow stops at the season; Back leaves the episodes from wherever the remote is. */
    @Test
    fun aHeldArrowDoesNotLeaveThePageAndBackDoes() {
        openEpisodes()
        awaitOn("Le départ")
        press(Key.DirectionLeft, millis = 1_500)
        awaitOn("Saison 1")
        press(Key.DirectionRight)
        awaitOn("Le départ")
        back()
        awaitOn("Épisodes")
        back()
        awaitOn("Alpha")
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun rightToLeftTheArrowsAreSwapped() {
        openEpisodes(LayoutDirection.Rtl)
        awaitOn("Le départ")
        press(Key.DirectionRight)
        awaitOn("Saison 1")
        press(Key.DirectionLeft)
        awaitOn("Le départ")
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        awaitOn("Épisodes")
        press(Key.DirectionRight)
        awaitOn("Alpha")
    }

    @Test
    fun itOpensOnTheEpisodeWatchedLastWhichPlaysFromWhereItStopped() {
        sample.last = "202"
        sample.resumes.value = mapOf("202" to MovieResume(1_500_000, 4_020_000, 1))
        openEpisodes()
        awaitOn("La fin")
        assertTrue(exists("25:00 / 1:07:00"))
        assertTrue(compose.onAllNodes(hasContentDescription("Arrêté à 25:00")).fetchSemanticsNodes().isNotEmpty())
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
        assertFalse(has(SERIES_PLAY_TAG))
        assertEquals(emptyList<String>(), sample.played)
        assertTrue(read.tryEmit(mapOf("202" to MovieResume(1_500_000, 4_020_000, 1))))
        awaitOn("Reprendre S2 E2 à 25:00")
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.isNotEmpty() }
        assertEquals(listOf("11 202 mp4 1500000"), sample.played)
    }

    /** Plays the episode under the remote to its end. */
    private fun playToTheEnd(lengthMs: Long = 2_460_000) {
        val before = sample.played.size
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.size > before && sample.engine.state.value == PlaybackState.Playing }
        end(lengthMs)
    }

    /** The one that plays reaches its end. */
    private fun end(lengthMs: Long = 2_460_000) {
        compose.runOnIdle {
            sample.engine.durationMs = lengthMs
            sample.engine.positionMs = lengthMs - 1_000
        }
        compose.mainClock.advanceTimeBy(1_500)
        compose.runOnIdle { sample.engine.stop() }
        compose.waitForIdle()
    }

    /** From a season to the next one, and it waits: with the time, and as the app goes behind and comes back. */
    @Test
    fun theEndOfAnEpisodeProposesTheNextOneWhichWaitsForTheViewer() {
        openEpisodes()
        awaitOn("Le départ")
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        playToTheEnd()
        awaitOn("Lire l’épisode suivant")
        listOf("Épisode suivant", "S2 E1 · Le retour", "S1 E3 · La nuit la plus longue du monde entier et des environs", "Retour : la liste").forEach { assertTrue(it, exists(it)) }
        compose.mainClock.advanceTimeBy(3_600_000)
        compose.runOnIdle { activity.pause().stop() }
        compose.mainClock.advanceTimeBy(60_000)
        compose.runOnIdle { activity.restart().resume() }
        compose.waitForIdle()
        assertEquals(listOf("11 103 mkv 0"), sample.played)
        assertEquals(listOf("plays", "stopped"), told)
        press(Key.DirectionCenter)
        await("Alpha · S2 E1 · Le retour")
        compose.waitUntil(5_000) { sample.engine.state.value == PlaybackState.Playing }
        assertEquals(listOf("11 103 mkv 0", "11 201 mp4 0"), sample.played)
        assertEquals(listOf("plays", "stopped", "plays"), told)
        // The one after it is proposed too.
        end()
        awaitOn("Lire l’épisode suivant")
        assertTrue(exists("S2 E2 · La fin"))
    }

    /** Back leads to the page, on the episode to watch. */
    @Test
    fun theNextOneIsDeclinedByBack() {
        openEpisodes()
        awaitOn("Le départ")
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        playToTheEnd()
        awaitOn("Lire l’épisode suivant")
        back()
        awaitOn("Le retour")
        assertFalse(has(NEXT_EPISODE_TAG))
        assertEquals(1, sample.played.size)
        back()
        awaitOn("Épisodes")
        back()
        awaitOn("Alpha")
    }

    @Test
    fun theNextOneThatWasBegunIsResumed() {
        sample.last = "101"
        sample.resumes.value = mapOf("102" to MovieResume(1_200_000, 2_400_000, 1))
        openEpisodes()
        awaitOn("Le départ")
        playToTheEnd()
        awaitOn("Reprendre à 20:00")
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.size == 2 }
        assertEquals("11 102 mkv 1200000", sample.played.last())
    }

    /** Nothing follows it: the page is there again, and says so. */
    @Test
    fun theEndOfTheLastEpisodeProposesNothing() {
        sample.last = "202"
        openEpisodes()
        awaitOn("La fin")
        playToTheEnd()
        awaitOn("La fin")
        assertFalse(has(NEXT_EPISODE_TAG))
        assertEquals(listOf("Dernier épisode vu"), toWatch())
        assertEquals(listOf("plays", "stopped"), told)
    }

    /** The key that is down as the episode ends is no answer, let go or held. */
    @Test
    fun theOkThatWasDownBeforeTheEndPlaysNothing() {
        openEpisodes()
        awaitOn("Le départ")
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.engine.state.value == PlaybackState.Playing }
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.DirectionCenter) }
        end()
        awaitOn("Lire l’épisode suivant")
        compose.onNode(isFocused()).performKeyInput {
            advanceEventTime(1_500)
            keyUp(Key.DirectionCenter)
        }
        compose.waitForIdle()
        assertTrue(has(NEXT_EPISODE_TAG))
        assertEquals(1, sample.played.size)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.size == 2 }
    }

    /** Plays the episode under the remote as far as [atMs] of the [lengthMs] its stream says, null for a stream that does not say. */
    private fun playTo(atMs: Long, lengthMs: Long?) {
        val before = sample.played.size
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { sample.played.size > before && sample.engine.state.value == PlaybackState.Playing }
        compose.runOnIdle {
            sample.engine.durationMs = lengthMs
            sample.engine.positionMs = atMs
        }
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitForIdle()
    }

    /** The stream that plays has nothing more to give. */
    private fun runDry() {
        compose.runOnIdle { sample.engine.end() }
        compose.waitForIdle()
    }

    /** Cut by the provider, a stream says it came to its end: the episode did not. */
    @Test
    fun aStreamThatStopsBeforeTheEndOfItsEpisodeProposesNothing() {
        openEpisodes()
        awaitOn("Le départ")
        playTo(600_000, 2_520_000)
        runDry()
        awaitOn("Le départ")
        assertFalse(has(NEXT_EPISODE_TAG))
        await("10:00 / 42:00")
        assertEquals(listOf("À reprendre", "S1 E1 · Le départ"), toWatch())
        assertEquals(1, sample.played.size)
    }

    @Test
    fun theEndOfAnEpisodeOfUnknownLengthProposesTheNextOne() {
        openEpisodes()
        awaitOn("Le départ")
        playTo(600_000, null)
        runDry()
        awaitOn("Lire l’épisode suivant")
    }

    /** A short notice in the place of the episode: nothing of what is known of the episode changes. */
    @Test
    fun aStreamFarShorterThanItsEpisodeMarksNothing() {
        val before = mapOf("102" to MovieResume(1_200_000, 2_400_000, 1))
        sample.last = "102"
        sample.resumes.value = before
        openEpisodes()
        awaitOn("Épisode 2")
        playTo(9_900, 10_000)
        runDry()
        awaitOn("Épisode 2")
        assertFalse(has(NEXT_EPISODE_TAG))
        assertEquals(emptySet<String>(), sample.seen.value)
        assertEquals(before, sample.resumes.value)
        assertEquals(listOf("À reprendre", "S1 E2 · Épisode 2"), toWatch())
    }

    /** The remote is back on it, and the one to go on with is still the same. */
    @Test
    fun anEpisodeOpenedByMistakeDoesNotBecomeTheOneToGoOnWith() {
        sample.last = "103"
        sample.resumes.value = mapOf("103" to MovieResume(600_000, 2_460_000, 1))
        openEpisodes()
        awaitOn("La nuit la plus longue du monde entier et des environs")
        press(Key.DirectionUp)
        awaitOn("Épisode 2")
        playTo(5_000, 2_400_000)
        back()
        awaitOn("Épisode 2")
        assertEquals(listOf("À reprendre", "S1 E3 · La nuit la plus longue du monde entier et des environs"), toWatch())
    }

    /** Begun long before, it opens where it was: left at once, it is not the last one watched for that. */
    @Test
    fun anEpisodeBegunBeforeAndOpenedByMistakeLeavesEverythingAsItWas() {
        val before = mapOf("102" to MovieResume(1_200_000, 2_400_000, 1), "103" to MovieResume(600_000, 2_460_000, 2))
        sample.last = "103"
        sample.resumes.value = before
        openEpisodes()
        awaitOn("La nuit la plus longue du monde entier et des environs")
        press(Key.DirectionUp)
        awaitOn("Épisode 2")
        playTo(1_205_000, 2_400_000)
        back()
        awaitOn("Épisode 2")
        assertEquals(before, sample.resumes.value)
        assertEquals("103", sample.last)
        // From its start by a long OK, it is the same: where it was is not lost.
        press(Key.DirectionCenter, millis = 1_500)
        compose.waitUntil(5_000) { sample.played.size == 2 && sample.engine.state.value == PlaybackState.Playing }
        assertEquals("11 102 mkv 0", sample.played.last())
        compose.mainClock.advanceTimeBy(1_500)
        back()
        awaitOn("Épisode 2")
        assertEquals(before, sample.resumes.value)
        assertEquals(listOf("À reprendre", "S1 E3 · La nuit la plus longue du monde entier et des environs"), toWatch())
    }

    /** The version proposed is that of the one that ended, and so is the one to watch. */
    @Test
    fun theNextEpisodeIsInTheLanguageOfTheOneThatEnded() {
        sample.episodes = listOf("101" to 1, "102" to 2).flatMap { (key, number) ->
            listOf("VF", "VOSTFR").map { EpisodeEntry("$key$it", 1, number, "Alpha - S01E0$number - Titre $number $it", 2_520_000, "mkv") }
        }
        openEpisodes()
        awaitOn("Titre 1 VF")
        press(Key.DirectionDown)
        awaitOn("Titre 1 VOSTFR")
        playToTheEnd(2_520_000)
        awaitOn("Lire l’épisode suivant")
        assertTrue(exists("S1 E2 · Titre 2 VOSTFR"))
        back()
        awaitOn("Titre 2 VOSTFR")
        assertEquals(listOf("À regarder", "S1 E2 · Titre 2 VOSTFR"), toWatch())
    }

    /** What is kept of it may be there only after the page is. */
    @Test
    fun theOneLeftOnItsWayBecomesTheOneToGoOnWith() {
        sample.writesIn = 300.milliseconds
        openEpisodes()
        awaitOn("Le départ")
        press(Key.DirectionDown)
        awaitOn("Épisode 2")
        playTo(600_000, 2_400_000)
        back()
        awaitOn("Épisode 2")
        await("10:00 / 40:00")
        assertEquals(listOf("À reprendre", "S1 E2 · Épisode 2"), toWatch())
    }

    /** Left during its last words, it is seen: the remote comes on the next one. */
    @Test
    fun theOneLeftOnceSeenGivesTheRemoteToTheNextOne() {
        openEpisodes()
        awaitOn("Le départ")
        playTo(2_500_000, 2_520_000)
        back()
        awaitOn("Épisode 2")
        assertEquals(listOf("À regarder", "S1 E2 · Épisode 2"), toWatch())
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
        awaitOn("Lire S1 E1")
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
            Triple(SeriesEpisodes.Known(sample.episodes, isReading = false), SERIES_PLAY_TAG, "OK : lire · Gauche ou Retour : revenir"),
        )) {
            known.value = state
            awaitTag(tag)
            compose.waitForIdle()
            assertEquals(tag, help, help())
        }
        press(Key.DirectionDown)
        awaitOn("Épisodes")
        assertEquals("OK : épisodes · Gauche ou Retour : revenir", help())
        press(Key.DirectionCenter)
        // On a season it leads to its episodes, and plays nothing.
        awaitOn("Le départ")
        assertEquals("OK : lire · Gauche : saisons · Retour : revenir", help())
        press(Key.DirectionLeft)
        awaitOn("Saison 1")
        assertEquals("Droite ou OK : épisodes · Gauche ou Retour : revenir", help())
        press(Key.DirectionCenter)
        awaitOn("Le départ")
        assertEquals("OK : lire · Gauche : saisons · Retour : revenir", help())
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

    /** The same would come again: it says why there is no episode, and offers nothing in vain. What is told of the series is there to read. */
    @Test
    fun aSeriesTooLargeSaysSoAndIsLeftAsAnyOther() {
        sample.answers += flowOf(SeriesEpisodes.Known(null, isReading = false, hasFailed = true, isTooLarge = true))
        sample.summaries = mapOf("11" to "Courte.")
        openAlpha()
        await("Cette série a trop d’épisodes pour être affichée sur cet appareil.")
        assertFalse(exists("Réessayer"))
        assertEquals("Retour : revenir", help())
        awaitSummary("Courte.")
        press(Key.DirectionLeft)
        awaitOn("Alpha")
        assertEquals(1, sample.asks)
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
        awaitOn("Lire S1 E1")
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
        openEpisodes()
        awaitOn("Le départ")
        press(Key.DirectionDown)
        awaitOn("Épisode 2")
        known.value = SeriesEpisodes.Known(sample.episodes.filter { it.key != "101" }, isReading = false)
        compose.waitUntil(5_000) { !exists("Le départ") }
        awaitOn("Épisode 2")
        assertFalse(has(SERIES_STALE_TAG))
        // The one under the remote is gone: it goes to the first one left.
        known.value = SeriesEpisodes.Known(sample.episodes.filter { it.key == "103" || it.season == 2 }, isReading = false)
        awaitOn("La nuit la plus longue du monde entier et des environs")
        known.value = SeriesEpisodes.Known(sample.episodes, isReading = false, hasFailed = true)
        awaitTag(SERIES_STALE_TAG)
        awaitOn("La nuit la plus longue du monde entier et des environs")
    }

    /** One far down a long season is in sight, with the remote on it. */
    @Test
    fun itOpensFarDownALongSeason() {
        sample.episodes = (1..60).map { sample.episodes[1].copy(key = "e$it", number = it, title = "Titre $it") } + sample.episodes.last()
        sample.last = "e47"
        openEpisodes()
        awaitOn("Titre 47")
        press(Key.DirectionLeft)
        awaitOn("Saison 1")
        press(Key.DirectionRight)
        awaitOn("Titre 47")
    }

    // ---- the episode to watch, and what was done with the others ----

    private fun toWatch() = compose.onNode(hasTestTag(SERIES_TO_WATCH_TAG)).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    /** The remote comes on what follows the last one seen, in the next season if need be, and the others say what was done with them. */
    @Test
    fun itOpensOnTheEpisodeThatFollowsTheLastOneSeen() {
        sample.last = "103"
        sample.seen.value = setOf("101", "103")
        openEpisodes()
        awaitOn("Le retour")
        assertEquals(listOf("À regarder", "S2 E1 · Le retour"), toWatch())
        assertTrue(exists("2 saisons · 6 épisodes · Drames"))
        press(Key.DirectionLeft)
        awaitOn("Saison 2")
        press(Key.DirectionUp)
        awaitOn("Saison 1")
        await("40 min")
        assertEquals("two of the three were seen", 2, compose.onAllNodes(hasText("vu")).fetchSemanticsNodes().size)
        assertEquals("the episode to watch does not follow the remote", listOf("À regarder", "S2 E1 · Le retour"), toWatch())
    }

    /** Taken off those to resume, a series is not one that was never watched. */
    @Test
    fun withoutTheLastOneItOpensOnTheOneBegunLast() {
        sample.seen.value = setOf("101")
        sample.resumes.value = mapOf("102" to MovieResume(600_000, 2_400_000, 9), "202" to MovieResume(600_000, 4_020_000, 5))
        openEpisodes()
        awaitOn("Épisode 2")
        assertEquals(listOf("À reprendre", "S1 E2 · Épisode 2"), toWatch())
    }

    @Test
    fun withoutTheLastOneNorAnyBegunItOpensAfterTheOnesSeen() {
        sample.seen.value = setOf("s1", "101", "103")
        openEpisodes()
        awaitOn("Le retour")
        assertEquals(listOf("À regarder", "S2 E1 · Le retour"), toWatch())
    }

    @Test
    fun aSeriesNeverWatchedStartsWithItsFirstEpisode() {
        openEpisodes()
        awaitOn("Le départ")
        assertEquals(listOf("Pour commencer", "S1 E1 · Le départ"), toWatch())
        assertFalse(exists("vu"))
    }

    /** A special is beside the series, which goes on from where it was, or stays over. */
    @Test
    fun aSpecialThatWasSeenLeavesTheSeriesWhereItWas() {
        sample.last = "s1"
        sample.seen.value = setOf("s1", "101", "102")
        openEpisodes()
        awaitOn("La nuit la plus longue du monde entier et des environs")
        assertEquals(listOf("À regarder", "S1 E3 · La nuit la plus longue du monde entier et des environs"), toWatch())
        back()
        awaitOn("Épisodes")
        back()
        awaitOn("Alpha")
        sample.seen.value = setOf("s1", "202")
        press(Key.DirectionCenter)
        toTheEpisodes()
        awaitOn("La fin")
        assertEquals(listOf("Dernier épisode vu"), toWatch())
    }

    @Test
    fun afterTheLastEpisodeOfAllTheSeriesIsOver() {
        sample.last = "202"
        sample.seen.value = setOf("202")
        openEpisodes()
        awaitOn("La fin")
        assertEquals(listOf("Dernier épisode vu"), toWatch())
    }

    /** Begun again, one that was seen is to be resumed, and a long OK plays it from its start. */
    @Test
    fun aLongOkPlaysAnEpisodeThatIsBegunFromItsStart() {
        sample.last = "101"
        sample.seen.value = setOf("101")
        sample.resumes.value = mapOf("101" to MovieResume(1_260_000, 2_520_000, 1))
        openEpisodes()
        awaitOn("Le départ")
        assertEquals(listOf("À reprendre", "S1 E1 · Le départ"), toWatch())
        assertFalse(exists("vu"))
        assertEquals("OK : lire · OK long : depuis le début · Gauche : saisons · Retour : revenir", help())
        press(Key.DirectionDown)
        awaitOn("Épisode 2")
        assertEquals("OK : lire · Gauche : saisons · Retour : revenir", help())
        press(Key.DirectionUp)
        press(Key.DirectionCenter, millis = 1_500)
        compose.waitUntil(5_000) { sample.engine.state.value == PlaybackState.Playing }
        compose.waitForIdle()
        assertEquals(listOf("11 101 mkv 0"), sample.played)
        // The rest of the press is not a key of the player.
        assertEquals(PlaybackState.Playing, sample.engine.state.value)
        back()
        awaitOn("Le départ")
    }

    /** A single season is not listed: the arrow to the start leaves the episodes. */
    @Test
    fun aSingleSeasonIsNotListed() {
        sample.episodes = sample.episodes.filter { it.season == 1 }
        openEpisodes()
        awaitOn("Le départ")
        assertFalse(has(SERIES_SEASONS_TAG))
        assertTrue(exists("1 saison · 3 épisodes · Drames"))
        assertEquals("OK : lire · Retour : revenir", help())
        press(Key.DirectionLeft)
        awaitOn("Épisodes")
    }

    /** The list read again has one season left, and the remote was on the other one. */
    @Test
    fun theSeasonsThatGoGiveTheRemoteToTheEpisodes() {
        val known = MutableStateFlow(SeriesEpisodes.Known(sample.episodes, isReading = true))
        sample.answers += known
        openEpisodes()
        awaitOn("Le départ")
        press(Key.DirectionLeft)
        awaitOn("Saison 1")
        known.value = SeriesEpisodes.Known(sample.episodes.filter { it.season == 2 }, isReading = false)
        awaitOn("Le retour")
        assertFalse(has(SERIES_SEASONS_TAG))
    }

    /** Far down the season that is left, the remote comes back on its episode. */
    @Test
    fun theSeasonsThatGoGiveTheRemoteBackToAnEpisodeFarDown() {
        val long = (1..60).map { sample.episodes[1].copy(key = "e$it", number = it, title = "Titre $it") }
        val known = MutableStateFlow(SeriesEpisodes.Known(long + sample.episodes.last(), isReading = true))
        sample.answers += known
        sample.last = "e47"
        openEpisodes()
        awaitOn("Titre 47")
        press(Key.DirectionLeft)
        awaitOn("Saison 1")
        known.value = SeriesEpisodes.Known(long, isReading = false)
        awaitOn("Titre 47")
        assertFalse(has(SERIES_SEASONS_TAG))
    }

    /** Those of the season that shows alone, once the remote rests; without one, the number of the episode stands for it. */
    @Test
    fun theImagesOfTheSeasonThatShowsAreAskedFor() {
        sample.images = mapOf("101" to "http://image.invalid/101", "201" to "http://image.invalid/201")
        openEpisodes()
        awaitOn("Le départ")
        compose.waitUntil(5_000) { sample.imagesAsked.size == 3 }
        assertEquals(listOf("11 101", "11 102", "11 103"), sample.imagesAsked.sorted())
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(STILL_MISSING_TAG), useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
    }
}
