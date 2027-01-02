package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.ListEdits
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** What a viewer does with the movies, in their lists, and with the categories: fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class TitleGesturesTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val language = Locale.getDefault()
    private val sample = SampleMovies().also { it.begun.value = emptyList() }
    private val one = sample.movie
    private val two = sample.of(sample.categories[0])[1]
    private val lists = SampleOwnTitles(emptyList(), "Weekend" to listOf(two))
    private val weekend = OwnLine.Playlist("0")
    private val organizer = SampleOrganizer(sample.shown, "source")
    private val held = HeldMovies()
    private val steps = BackSteps()
    private val departures = MutableStateFlow(0)
    private val hidden = MutableStateFlow(emptyList<HiddenItem>())
    private val loop = SceneLoop()
    private val editing = ListEditing(hidden, ListEdits(CoroutineScope(loop)) { CompletableDeferred(GestureEnd.Done) })
    private var nanos = 0L
    private val scene by lazy {
        val source = sample.source()
        ImageComposeScene(600, 900, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides departures) { MoviesScreen(source, held, sample.still(), {}, editing = editing) } }
        }
    }

    @BeforeTest
    fun inEnglish() {
        Locale.setDefault(Locale.ENGLISH)
        sample.lists = lists
        sample.organizers["source"] = organizer
    }

    @AfterTest
    fun stop() {
        scene.close()
        Locale.setDefault(language)
    }

    private fun frames(count: Int) = repeat(count) { Thread.sleep(20); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }

    private fun until(what: String, condition: () -> Boolean) {
        if (!comes({ frames(1) }, condition)) error("never: $what, ${words()}")
    }

    private fun nodes(): List<SemanticsNode> = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }

    private fun SemanticsNode.says(): String = (config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()).joinToString(" ")

    private fun words() = nodes().map { it.says() }.filter { it.isNotEmpty() }

    private fun shows(text: String) = words().any { text in it }

    private fun isTouchable(text: String) = nodes().any { text in it.says() && SemanticsActions.OnClick in it.config }

    private fun touchable(text: String): SemanticsNode = nodes().firstOrNull { text in it.says() && SemanticsActions.OnClick in it.config } ?: error("no $text in ${words()}")

    private fun click(text: String) {
        until(text) { isTouchable(text) }
        checkNotNull(touchable(text).config[SemanticsActions.OnClick].action)()
        frames(5)
    }

    /** As [click], in the menu that is open: the screen under it may have the same words. */
    private fun choose(text: String) {
        until(text) { isTouchable(text) }
        checkNotNull(nodes().last { text in it.says() && SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action)()
        frames(5)
    }

    private fun hold(text: String) {
        until("a menu of $text") { isTouchable(text) && SemanticsActions.OnLongClick in touchable(text).config }
        checkNotNull(touchable(text).config[SemanticsActions.OnLongClick].action)()
        frames(5)
    }

    private fun type(name: String) {
        nodes().single { SemanticsActions.SetText in it.config }.config[SemanticsActions.SetText].action!!(AnnotatedString(name))
        frames(3)
    }

    // --- the lists

    @Test
    fun aMovieGoesAmongTheFavouritesFromItsPosterAndOutOfThemAndThatIsTakenBack() {
        hold(one.title)
        click("Add to favourites")
        until("told") { shows("Added to favourites") }
        assertEquals(listOf(one), lists.titles(OwnLine.Favourites))
        assertFalse(isTouchable("Undo"), "the same menu takes it out")
        hold(one.title)
        click("Remove from favourites")
        until("told") { shows("Removed from favourites") }
        assertEquals(emptyList(), lists.titles(OwnLine.Favourites))
        click("Undo")
        until("put back") { lists.titles(OwnLine.Favourites) == listOf(one) }
        until("told") { shows("Undone") }
    }

    @Test
    fun theSheetPutsAMovieInTheListsToo() {
        held.open(one)
        click("Add to favourites")
        until("told") { shows("Added to favourites") }
        assertEquals(listOf(one), lists.titles(OwnLine.Favourites))
        until("the other way") { isTouchable("Remove from favourites") }
        click("Add to a playlist")
        until("how many it has") { shows("1 movie") }
        click("Weekend")
        until("told") { shows("Added to “") }
        assertEquals(listOf(two, one), lists.titles(weekend))
    }

    @Test
    fun aGestureThatIsRefusedIsNotToldToBeDone() {
        lists.end = GestureEnd.Failed
        hold(one.title)
        click("Add to favourites")
        until("told") { shows("The change could not be saved.") }
        assertFalse(shows("Added to"))
        assertFalse(isTouchable("Undo"))
        assertEquals(emptyList(), lists.titles(OwnLine.Favourites))
    }

    @Test
    fun oneThatIsInThePlaylistAlreadyIsNotPutThereTwice() {
        hold(two.title)
        click("Add to a playlist")
        until("that it is there") { shows("already in it") }
        choose("Weekend")
        until("told") { shows("Already in “") }
        assertEquals(listOf(two), lists.titles(weekend))
    }

    @Test
    fun aPlaylistMadeFromAMovieHasItAndItsNameIsOfNoOther() {
        hold(one.title)
        click("Add to a playlist")
        until("the playlists") { shows("Add “") }
        choose("New playlist")
        until("the name") { shows("Name of the playlist") }
        type(" weekend ")
        click("Save")
        assertTrue(shows("Another playlist has this name already."))
        type("Evenings")
        assertFalse(shows("Another playlist has this name already."))
        click("Save")
        until("made") { shows("Playlist created") }
        assertEquals(listOf(one), lists.now.value?.single { it.name == "Evenings" }?.titles)
        assertNull(held.ownLine, "the viewer stays on the movie")
    }

    @Test
    fun aPlaylistMadeOfNothingOpensAndTellsHowToFillIt() {
        click("New playlist")
        click("Save")
        until("its page") { held.ownLine != null && shows("No movie here.") }
        assertEquals("Playlist 1", lists.now.value?.last()?.name)
        assertTrue(steps.back())
        frames(5)
        assertNull(held.ownLine)
    }

    @Test
    fun aPlaylistIsRenamedThenDeletedOnceThatIsConfirmedAndThatIsTakenBack() {
        click("Weekend")
        until("its page") { held.ownLine == weekend }
        click("Actions for")
        click("Rename the playlist")
        until("the name") { shows("Name of the playlist") }
        type("Sundays")
        click("Save")
        until("renamed") { shows("Playlist renamed") }
        click("Actions for")
        click("Delete the playlist")
        until("the question") { shows("Delete “") }
        assertEquals("Sundays", lists.now.value?.last()?.name, "not before it is confirmed")
        nodes().single { it.says() == "Delete" && SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!()
        until("its page closes") { held.ownLine == null && lists.titles(weekend) == null }
        click("Undo")
        until("back") { lists.titles(weekend) == listOf(two) }
        until("its line") { isTouchable("Sundays") }
    }

    @Test
    fun aMovieTakenOutOfAPlaylistIsPutBackInItsPlace() {
        lists.now.value = lists.now.value?.map { if (it.line == weekend) it.copy(titles = listOf(one, two)) else it }
        click("Weekend")
        until("its page") { held.ownLine == weekend }
        hold(one.title)
        click("Remove from the playlist")
        until("told") { shows("Removed from “") }
        assertEquals(listOf(two), lists.titles(weekend))
        click("Undo")
        until("put back") { lists.titles(weekend) == listOf(one, two) }
    }

    @Test
    fun theListsOfSeveralSourcesNameThatOfEachMovie() {
        sample.ofTwoSources()
        val other = sample.of(sample.shown.value.categories[4])[2]
        lists.now.value = lists.now.value?.map { if (it.line == weekend) it.copy(titles = listOf(two, other)) else it }
        click("Weekend")
        until("both") { nodes().any { two.title in it.says() && "Hexa" in it.says() } && nodes().any { other.title in it.says() && "Ponant" in it.says() } }
    }

    @Test
    fun aListWhoseMoviesAreInNoCatalogueNowIsNotToldToBeEmpty() {
        lists.now.value = lists.now.value?.map { if (it.line == weekend) it.copy(titles = emptyList(), isAway = true) else it }
        click("Weekend")
        until("why") { shows("None of these movies is in the catalogues for now.") }
        assertFalse(shows("No movie here."))
    }

    /** As the screen is come back to on a slow device. */
    @Test
    fun aPlaylistThatIsOpenWaitsForTheListsToBeReadHoweverLongThatTakes() {
        lists.reading = CompletableDeferred()
        held.openOwn(weekend)
        val began = TimeSource.Monotonic.markNow()
        while (began.elapsedNow() < 3.seconds) frames(5)
        assertEquals(weekend, held.ownLine)
        assertTrue(shows("Loading"))
        lists.reading.complete(Unit)
        until("its movie") { isTouchable(two.title) }
        assertEquals(weekend, held.ownLine)
    }

    /** The profile changed while the screen was away, or the playlist was deleted elsewhere. */
    @Test
    fun aPlaylistThatIsNotAmongTheListsOnceTheyAreReadCloses() {
        held.openOwn(OwnLine.Playlist("gone"))
        until("closed") { held.ownLine == null }
        lists.now.value = null
        frames(5)
        held.openOwn(weekend)
        until("closed for a viewer without lists") { held.ownLine == null }
    }

    @Test
    fun theRightButtonOfAMouseOpensTheMenuOfAMovie() {
        until("the rows") { isTouchable(one.title) }
        frames(10)
        val at = touchable(one.title).boundsInRoot.center
        scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
        frames(2)
        scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, buttons = PointerButtons(), button = PointerButton.Secondary)
        until("the menu") { isTouchable("Add to favourites") }
        assertNull(held.sheet)
    }

    // --- a viewer who has none

    @Test
    fun nothingIsOfferedToAViewerWithoutLists() {
        lists.now.value = null
        until("the rows") { shows(one.title) }
        frames(10)
        assertFalse(SemanticsActions.OnLongClick in touchable(one.title).config)
        assertFalse(SemanticsActions.OnLongClick in touchable("Aventure").config)
        assertFalse(shows("Favourites") || shows("New playlist") || shows("Actions for"))
        held.open(one)
        until("the sheet") { shows("Play") }
        frames(10)
        assertFalse(isTouchable("Add to"))
    }

    /** As the profile becomes a child's under the screen. */
    @Test
    fun allThatIsDoneWithTheListsEndsAsTheyGo() {
        hold(one.title)
        until("the menu") { isTouchable("Add to favourites") }
        lists.now.value = null
        until("no menu") { !isTouchable("Add to favourites") }
        lists.now.value = SampleOwnTitles(listOf(one)).now.value
        click("Favourites")
        until("its page") { held.ownLine == OwnLine.Favourites }
        lists.now.value = null
        until("closed") { held.ownLine == null }
        frames(5)
        assertFalse(shows("Favourites"))
        lists.now.value = SampleOwnTitles().now.value
        hold("Aventure")
        click("Hide several")
        until("ticked") { held.ticks != null }
        lists.now.value = null
        until("no more") { held.ticks == null && !steps.isOpen }
        assertTrue(shows(one.title))
    }

    @Test
    fun whoeverComesBackToTheAppIsAskedAndToldNothing() {
        hold(one.title)
        click("Add to favourites")
        until("told") { shows("Added to favourites") }
        hold(one.title)
        click("Add to a playlist")
        until("the playlists") { shows("Add “") }
        departures.value++
        until("gone") { !shows("Add “") && !shows("Added to favourites") }
    }

    // --- the categories

    @Test
    fun aCategoryIsHiddenFromItsMenuAndThatIsTakenBack() {
        hold("Aventure")
        click("Hide the category")
        until("hidden") { !isTouchable("Aventure") && shows("Category hidden") }
        click("Undo")
        until("back") { isTouchable("Aventure") }
    }

    @Test
    fun aCategoryMovesAmongThoseOfItsSourceAlone() {
        sample.ofTwoSources()
        hold("Aventure")
        click("Move in the list")
        until("the order") { held.move != null && isTouchable("Move to the end") }
        assertEquals(listOf("Aventure", "Comédie", "Drame"), held.move?.shown?.map { it.name })
        click("Move to the end")
        click("Confirm")
        until("written") { organizer.moved.isNotEmpty() && held.move == null }
        assertEquals(listOf(Triple("0", "2", null)), organizer.moved.toList())
        until("told") { shows("New order saved") }
    }

    @Test
    fun anOrderThatIsNotWrittenStaysThereToBeTriedAgain() {
        organizer.end = GestureEnd.Failed
        hold("Aventure")
        click("Move in the list")
        click("Move to the end")
        click("Confirm")
        until("told") { shows("The change could not be saved.") }
        assertTrue(held.move != null)
        steps.back()
        frames(5)
        assertNull(held.move)
    }

    /** A source that nothing arranges has no menu for its categories. */
    @Test
    fun theCategoriesOfASourceThatIsNotArrangedHaveNoMenu() {
        sample.ofTwoSources()
        sample.organizers.clear()
        until("the rows") { shows("Favourites") && isTouchable("Aventure") }
        assertFalse(SemanticsActions.OnLongClick in touchable("Aventure").config)
    }

    @Test
    fun severalCategoriesAreHiddenAtOnceAndLeavingThemIsAskedFirst() {
        hold("Aventure")
        click("Hide several")
        until("the ticks") { held.ticks?.keys == setOf("0") }
        click("Drame")
        assertEquals(setOf("0", "2"), held.ticks?.keys)
        steps.back()
        until("the question") { shows("Give up the selection?") }
        click("Continue")
        assertEquals(setOf("0", "2"), held.ticks?.keys)
        nodes().single { it.says() == "Hide" && SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!()
        until("hidden") { held.ticks == null && shows("2 categories hidden") }
        assertEquals(listOf("1", "3", "4", "5"), sample.shown.value.categories.map { it.key })
    }

    /** Whichever source they are of; and it leads to the categories of the movies alone. */
    @Test
    fun aViewerWhoHidEveryCategoryIsToldSoAndLedToThem() {
        hidden.value = listOf(HiddenItem(TitleCategory(TitleKind.MOVIES, "source", "0"), "Aventure"), HiddenItem(TitleCategory(TitleKind.SERIES, "source", "0"), "Feuilletons"), HiddenItem(Country("FR")))
        until("the rows") { isTouchable("Aventure") }
        hold("Aventure")
        click("Hide several")
        click("Tick all")
        nodes().single { it.says() == "Hide" && SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!()
        until("told") { shows("Every category is hidden.") }
        assertTrue(shows("Favourites"), "the lists are there still")
        assertFalse(shows("This source has no movies."))
        nodes().single { it.says() == "Hidden items" && SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!()
        until("them") { held.showsHidden && isTouchable("Show again") }
        assertTrue(shows("Aventure"))
        assertFalse(shows("Feuilletons"))
        steps.back()
        frames(5)
        assertFalse(held.showsHidden)
    }

    @Test
    fun aCatalogueThatCannotBeReadIsNotToldToBeEmpty() {
        sample.shown.value = MoviesShown(emptyList(), MoviesNotice.FAILED)
        until("told") { shows("The movies could not be loaded.") }
        assertFalse(shows("This source has no movies.") || shows("Every category is hidden.") || shows("No movie here."))
    }
}
