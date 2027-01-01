package io.github.zimbrel.qorvel.ui.series

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.movies.LocalMoviePosters
import io.github.zimbrel.qorvel.ui.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.ui.movies.MoviePosters
import io.github.zimbrel.qorvel.ui.movies.MovieSession
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.SampleOrganizer
import io.github.zimbrel.qorvel.ui.movies.SampleOwnTitles
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** The series as they are gone through: fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class SeriesScreenTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val language = Locale.getDefault()
    private val sample = SampleSeries()
    private val held = HeldSeries()
    private val steps = BackSteps()

    /** Those of the series are asked of [sample]. */
    private val posters = MoviePosters(
        addressOf = { null },
        loader = {
            object : LogoLoader {
                override fun cached(logo: Logo, px: Int): ImageBitmap? = null
                override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = null
            }
        },
    )

    /** What was asked to be played, and from where. */
    private val opened = mutableListOf<Pair<MovieTitle, Long?>>()
    private var playing by mutableStateOf(sample.still(open = { title, from -> opened += title to from }))
    private var fontScale = 1f
    private var room = Constraints.fixed(360, 740)
    private val loop = SceneLoop()
    private var nanos = 0L
    private val source by lazy { sample.source() }
    private var made: ImageComposeScene? = null
    private val scene
        get() = made ?: ImageComposeScene(room.maxWidth, room.maxHeight, density = Density(1f, fontScale), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalBackSteps provides steps, LocalMoviePosters provides posters) {
                    MainFrame(MainEntry.SERIES, {}, reduced = { ReducedBar("Hexa", {}) }) { SeriesScreen(source, held, playing, {}) }
                }
            }
        }.also { made = it }

    @BeforeTest
    fun inEnglish() = Locale.setDefault(Locale.ENGLISH)

    @AfterTest
    fun stop() {
        made?.close()
        Locale.setDefault(language)
    }

    private fun frames(count: Int) = repeat(count) { Thread.sleep(20); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }

    private fun until(what: String, condition: () -> Boolean) {
        repeat(200) { if (condition()) return else frames(1) }
        error("never: $what, ${words()}")
    }

    private fun nodes(): List<SemanticsNode> = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }

    private fun SemanticsNode.says(): String = (config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()).joinToString(" ")

    private fun words() = nodes().map { it.says() }.filter { it.isNotEmpty() }

    private fun shows(text: String) = words().any { text in it }

    private fun touchable(text: String): SemanticsNode = nodes().firstOrNull { text in it.says() && SemanticsActions.OnClick in it.config } ?: error("no $text in ${words()}")

    private fun isTouchable(text: String) = nodes().any { text in it.says() && SemanticsActions.OnClick in it.config }

    private fun click(text: String) {
        checkNotNull(touchable(text).config[SemanticsActions.OnClick].action)()
        frames(5)
    }

    private fun hold(text: String) {
        checkNotNull(touchable(text).config[SemanticsActions.OnLongClick].action)()
        frames(5)
    }

    private fun page(waitFor: String = "S2 E4") {
        frames(5)
        held.open(sample.one)
        until("its page") { shows(waitFor) }
    }

    private fun episode(key: String): EpisodeEntry = sample.episodes.first { it.key == key }

    private fun ends(key: String, positionMs: Long = 2_870_000) {
        playing = sample.still(ended = episode(key), positionMs = positionMs, open = { title, from -> opened += title to from })
        frames(10)
    }

    @Test
    fun theEpisodesAreAskedForTheSeriesThatOpensAloneWhateverIsGoneThrough() {
        until("the rows") { shows("Drame") }
        for (y in 100..600 step 50) { scene.sendPointerEvent(PointerEventType.Move, Offset(180f, y.toFloat())); frames(1) }
        repeat(10) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(180f, 400f), scrollDelta = Offset(0f, 3f)); frames(2) }
        frames(20)
        assertEquals(emptyList(), sample.asked.toList(), "neither passed over nor scrolled by")
        page()
        repeat(10) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(180f, 400f), scrollDelta = Offset(0f, 3f)); frames(2) }
        click("Season 3")
        assertEquals(listOf(sample.one to false), sample.asked.toList(), "once, and never insisted on")
    }

    @Test
    fun afterAFailureEachTouchAsksAgainOnce() {
        sample.known.value = SeriesEpisodes.Known(null, isReading = false, hasFailed = true)
        page(waitFor = "Try again")
        click("Try again")
        until("asked again") { sample.asked.size == 2 }
        frames(20)
        assertEquals(listOf(false, true), sample.asked.map { it.second })
        sample.known.value = SeriesEpisodes.Known(null, isReading = false, hasFailed = true, mustWait = true)
        frames(5)
        assertFalse(isTouchable("Try again"), "it would send nothing")
    }

    @Test
    fun anEpisodeGoesOnFromWhereItStoppedOrFromItsStartWhereThatIsAskedFor() {
        page()
        click("Resume S2 E4")
        assertEquals("2-4" to 1_122_000L, opened.single().let { (title, from) -> title.entry.key to from })
        assertEquals(sample.one.entry.key, opened.single().first.seriesKey)
        click("From the beginning")
        assertEquals("2-4" to 0L, opened.last().let { (title, from) -> title.entry.key to from })
        click("1 · ")
        assertEquals("2-1" to null, opened.last().let { (title, from) -> title.entry.key to from })
    }

    /** Whichever its episode, unless it is as good as the place that the page goes on from. */
    @Test
    fun anEpisodeHeardOfTooLateIsOfferedBesideTheOneToGoOnWith() {
        page()
        sample.misses("2-4", MovieResume(1_130_000, 2_880_000, 5, "Bedroom"))
        frames(20)
        assertFalse(shows("Bedroom"))
        sample.misses("9-9", MovieResume(1_800_000, 2_880_000, 5, "Bedroom"))
        frames(20)
        assertFalse(shows("Bedroom"), "it is there no more")
        sample.misses("2-4", MovieResume(1_800_000, 2_880_000, 5, "Bedroom"))
        until("the same episode, further") { isTouchable("Resume S2 E4 at 30:00 (Bedroom)") }
        sample.misses("2-6", MovieResume(1_800_000, 2_880_000, 5, "Bedroom"))
        until("another one") { isTouchable("Resume S2 E6 at 30:00 (Bedroom)") }
        assertTrue(isTouchable("Resume S2 E4 at 18:42"))
        click("Resume S2 E6")
        assertEquals("2-6" to 1_800_000L, opened.single().let { (title, from) -> title.entry.key to from })
        sample.watched.value = WatchedSeries("3-8", EpisodeMarks(emptyMap(), sample.episodes.map { it.key }.toSet()))
        until("all of it was seen here") { !shows("Resume S2 E4") }
        assertTrue(isTouchable("Resume S2 E6 at 30:00 (Bedroom)"))
    }

    @Test
    fun aLongPressOnAnEpisodeThatWasBegunPlaysItFromItsStart() {
        room = Constraints.fixed(1280, 800)
        page()
        hold("Episode 4 18:42")
        // The one of the menu, over that of the page.
        nodes().last { it.says() == "From the beginning" }.let { checkNotNull(it.config[SemanticsActions.OnClick].action)() }
        frames(5)
        assertEquals("2-4" to 0L, opened.single().let { (title, from) -> title.entry.key to from })
    }

    @Test
    fun nothingIsPlayedBeforeItIsKnownWhereItStopped() {
        held.placeIn(sample.one).known = sample.known.value
        val unread = sample.source().let { SeriesTitles(it.titles, it.episodes, { emptyFlow() }, it.summaryOf, it.posterOf, it.seriesOf) }
        made = ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) { UiAppTheme { SeriesScreen(unread, held, playing, {}) } }
        held.open(sample.one)
        until("its page") { shows("Loading the episodes") }
        frames(10)
        assertFalse(shows("Play") || shows("Resume"), "${words()}")
    }

    @Test
    fun theNextEpisodeIsProposedAndNeverStartsByItself() {
        page()
        ends("2-4")
        until("proposed") { shows("Next episode") && shows("S2 E5") }
        frames(100)
        assertEquals(emptyList(), opened.toList(), "by itself")
        click("Play the next episode")
        assertEquals("2-5" to null, opened.single().let { (title, from) -> title.entry.key to from })
    }

    @Test
    fun afterTheLastOneOfASeasonItIsTheNextSeasonWhoseEpisodesShow() {
        page()
        ends("2-8")
        until("proposed") { shows("S3 E1") }
        assertEquals(3, held.placeIn(sample.one).season)
        assertEquals(emptyList(), opened.toList())
    }

    @Test
    fun nothingIsProposedAfterTheLastOfAllNorAfterAStreamThatWasCut() {
        page()
        ends("3-8")
        assertFalse(shows("Next episode"), "after the last one")
        ends("2-4", positionMs = 900_000)
        assertFalse(shows("Next episode"), "it was cut")
    }

    /** Whether it is in the window, not above the edge of a list. */
    private fun isInSight(text: String) = nodes().any { text in it.says() && it.boundsInRoot.height >= 30f }

    private fun scroll(times: Int, x: Float = 180f, by: Float = 4f) = repeat(times) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(x, 200f), scrollDelta = Offset(0f, by)); frames(2) }

    /** As the app shows its screens again, turned: what is held stays, the rest is made anew. */
    private fun turned(width: Int, height: Int) {
        made?.close()
        made = null
        room = Constraints.fixed(width, height)
        nanos = 0
        frames(10)
    }

    @Test
    fun theListGoesUpToTheNextEpisodeOnceAndStaysWhereTheViewerLeavesItAfter() {
        page()
        scroll(12)
        assertTrue(held.placeIn(sample.one).top != null, "far down")
        ends("2-6")
        until("in sight") { isInSight("Play the next episode") }
        scroll(12)
        val left = checkNotNull(held.placeIn(sample.one).top)
        assertFalse(isInSight("Play the next episode"))
        frames(40)
        assertEquals(left, held.placeIn(sample.one).top)
        turned(360, 740)
        assertFalse(isInSight("Play the next episode"), "nor once the screens are made again")
        playing = sample.still()
        frames(5)
        ends("2-6")
        until("in sight at the next end") { isInSight("Play the next episode") }
    }

    @Test
    fun turnedUprightAfterAnEndTheListGoesUpToTheNextEpisode() {
        room = Constraints.fixed(740, 360)
        page()
        scroll(6, x = 600f)
        assertTrue(held.placeIn(sample.one).top != null, "far down")
        ends("2-6")
        until("beside the list") { isInSight("Next episode") }
        turned(360, 740)
        until("in sight") { isInSight("Play the next episode") }
    }

    @Test
    fun besideTheListTooTheNextEpisodeIsInSight() {
        room = Constraints.fixed(740, 360)
        fontScale = 2f
        page()
        scroll(6, x = 200f, by = 10f)
        assertFalse(isInSight(sample.one.title), "far down")
        ends("2-6")
        until("in sight") { isInSight("Next episode") }
    }

    @Test
    fun noImageIsAskedForWhileTheEpisodesRunUnderTheFinger() {
        page()
        until("those in sight") { sample.pictured.any { it.seriesKey != null } }
        frames(20)
        sample.pictured.clear()
        fun touch(type: PointerEventType, y: Float) = scene.sendPointerEvent(type, Offset(180f, y), type = PointerType.Touch)
        touch(PointerEventType.Press, 600f)
        for (y in 580 downTo 120 step 20) { touch(PointerEventType.Move, y.toFloat()); frames(1) }
        frames(30)
        assertEquals(emptyList(), sample.pictured.toList(), "the finger is still on it")
        touch(PointerEventType.Release, 120f)
        until("at rest") { sample.pictured.any { it.seriesKey != null } }
    }

    @Test
    fun thePageOfASeriesWhoseSourceIsGoneCloses() {
        page()
        sample.sources.value = setOf("source", "other")
        frames(10)
        assertEquals(sample.one, held.titles.sheet)
        sample.sources.value = setOf("other")
        until("closed") { held.titles.sheet == null }
    }

    @Test
    fun aSeriesTakenOutOfThoseBegunIsToldAndPutBack() {
        var isOut = false
        val begun = sample.begun.value
        sample.leave = { series -> isOut = true; sample.begun.value = begun.filter { it.movie != series }; { isOut = false; sample.begun.value = begun; true } }
        until("the rows") { shows("Continue watching") }
        hold(sample.one.title)
        click("Remove from")
        until("told") { isOut && shows("Undo") }
        assertEquals(1, sample.begun.value.size)
        click("Undo")
        until("put back") { !isOut }
        assertEquals(begun, sample.begun.value)
        assertFalse(isTouchable("Undo"))
    }

    @Test
    fun aTitleOfACategoryHasNoSuchMenu() {
        sample.begun.value = emptyList()
        until("the rows") { shows(sample.one.title) }
        assertFalse(SemanticsActions.OnLongClick in touchable(sample.one.title).config)
    }

    @Test
    fun aSeriesIsAFavouriteFromItsPageAndShowsAmongThemUnderTheWordsOfTheSeries() {
        val lists = SampleOwnTitles()
        sample.lists = lists
        page()
        click("Add to favourites")
        until("told") { shows("Added to favourites") }
        assertEquals(listOf(sample.one), lists.titles(OwnLine.Favourites))
        until("the other way") { isTouchable("Remove from favourites") }
        steps.back()
        until("the favourites") { shows("1 series") }
        held.titles.openOwn(OwnLine.Favourites)
        frames(10)
        click(sample.one.title)
        assertEquals(sample.one, held.titles.sheet)
    }

    /** As those of the movies, from the same menu. */
    @Test
    fun aCategoryOfTheSeriesIsHiddenFromItsMenuAndThatIsTakenBack() {
        sample.lists = SampleOwnTitles()
        sample.organizer = SampleOrganizer(sample.shown, "source")
        until("its menu") { isTouchable("Drame") && SemanticsActions.OnLongClick in touchable("Drame").config }
        hold("Drame")
        until("what it offers") { isTouchable("Hide the category") }
        click("Hide the category")
        until("hidden") { shows("Category hidden") && !isTouchable("Drame") }
        assertEquals(listOf("1", "2", "3", "4"), sample.shown.value.categories.map { it.key })
        click("Undo")
        until("back") { isTouchable("Drame") }
    }

    /** Its episodes have the page then, and the next one. */
    @Test
    fun whatPutsASeriesInTheListsIsNotThereWhileTheNextEpisodeIsProposed() {
        sample.lists = SampleOwnTitles()
        page()
        assertTrue(isTouchable("Add to a playlist"))
        ends("2-4")
        until("proposed") { shows("S2 E5") }
        assertFalse(isTouchable("Add to a playlist"))
    }

    @Test
    fun backLeadsWhereThePageWasOpenedFromAndNoFurtherOnceTheViewerCameByTheMenu() {
        var returned = 0
        frames(5)
        held.open(sample.one, onLeft = { returned++ })
        until("its page") { shows("S2 E4") }
        assertTrue(steps.back())
        frames(5)
        assertEquals(1, returned)
        assertNull(held.titles.sheet)
        held.open(sample.one, onLeft = { returned++ })
        held.settle()
        frames(5)
        steps.back()
        frames(5)
        assertEquals(1, returned)
        assertFalse(steps.isOpen)
    }

    @Test
    fun turnedAndLeftForAnotherScreenThePageKeepsItsSeasonAndItsEpisode() {
        page()
        click("Season 3")
        until("its episodes") { held.placeIn(sample.one).season == 3 }
        repeat(12) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(180f, 400f), scrollDelta = Offset(0f, 4f)); frames(2) }
        val top = checkNotNull(held.placeIn(sample.one).top) { "scrolled to none" }
        made!!.close()
        // As the app shows its screens again, turned: what is held stays, the rest is made anew.
        made = null
        room = Constraints.fixed(740, 360)
        nanos = 0
        until("its page") { shows("Season 3") }
        frames(10)
        assertEquals(top, held.placeIn(sample.one).top)
        val title = episode(top).title.ifEmpty { "Episode ${episode(top).number}" }
        val shown = nodes().first { title in it.says() && SemanticsActions.OnClick in it.config }.boundsInRoot
        assertTrue(shown.height > 0 && shown.top < 304, "$title at $shown")
        assertEquals(3, held.placeIn(sample.one).season)
        assertEquals(listOf(false), sample.asked.map { it.second }.distinct(), "nothing insisted on")
    }

    @Test
    fun anEpisodeThatPlaysHasItsPageWhateverWasOpen() {
        frames(5)
        val engine = FakePlaybackEngine<Any>()
        val player = MoviePlayerSource({ _, from -> PlaybackItem("http://stream.invalid/1", startMs = from) }, { _, _, _ -> }, {}, { null })
        val session = MovieSession(CoroutineScope(loop), engine, player, sample.played(episode("2-4")), 0).also { it.start() }
        playing = sample.playing(session)
        until("its page") { held.titles.sheet == sample.one && shows("Pause") }
        session.close()
    }

    @Test
    fun aSummaryThatIsCutIsReadWholeOnceTouchedAndCutAgainAfter() {
        page()
        until("cut") { isTouchable("Au bord d’un canal") }
        val cut = touchable("Au bord d’un canal").boundsInRoot.height
        assertTrue(SemanticsActions.Expand in touchable("Au bord d’un canal").config, "said to the screen reader")
        assertFalse(SemanticsActions.Collapse in touchable("Au bord d’un canal").config)
        click("Au bord d’un canal")
        val whole = touchable("Au bord d’un canal").boundsInRoot.height
        assertTrue(whole > cut * 1.5f, "$cut then $whole")
        assertTrue(held.placeIn(sample.one).isTold)
        assertTrue(SemanticsActions.Collapse in touchable("Au bord d’un canal").config)
        assertFalse(SemanticsActions.Expand in touchable("Au bord d’un canal").config)
        click("Au bord d’un canal")
        assertEquals(cut, touchable("Au bord d’un canal").boundsInRoot.height)
    }

    @Test
    fun aSummaryThatIsWholeIsNoButton() {
        sample.summary = "Court."
        page()
        until("told") { shows("Court.") }
        assertFalse(isTouchable("Court."))
    }

    /** On its side a phone has 256 dp for the page under its way back, less in the largest texts than what they take. */
    @Test
    fun sidewaysWhatGoesOnIsAboveTheEdgeInTheLargestTextsAndInEveryLanguage() {
        room = Constraints.fixed(740, 360)
        for (tag in listOf("fr", "en", "nl", "de", "es")) for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            fontScale = scale
            made?.close()
            made = null
            nanos = 0
            held.open(sample.one)
            until("its page in $tag") { nodes().any { "S2 E4" in it.says() && "18:42" in it.says() && SemanticsActions.OnClick in it.config } }
            frames(5)
            val button = touchable("18:42")
            // What it is cut to, against what it asks for.
            assertEquals(button.size.height.toFloat(), button.boundsInRoot.height, 1f, "$tag at $scale: ${button.boundsInRoot}")
        }
    }
}
