package io.github.zimbrel.qorvel.ui.search

import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.assertTrue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.FoundProgramme
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.guide.SampleGuide
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.search_none
import io.github.zimbrel.qorvel.resources.search_recent
import io.github.zimbrel.qorvel.resources.search_recent_clear
import io.github.zimbrel.qorvel.resources.search_recent_clear_ask
import io.github.zimbrel.qorvel.resources.search_recent_remove_one
import io.github.zimbrel.qorvel.resources.search_recent_removed
import io.github.zimbrel.qorvel.resources.search_too_short
import io.github.zimbrel.qorvel.resources.settings_clear_recent_confirm
import io.github.zimbrel.qorvel.ui.movies.FoundMovies
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.SampleOwnTitles
import org.jetbrains.compose.resources.StringResource
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import org.junit.rules.TestRule

/** The search as it is typed: fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class SearchScreenTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val sample = SampleGuide(channelsInFirstGroup = 400)
    private val asked = CopyOnWriteArrayList<List<String>>()
    private val held = HeldSearch()
    private val searches = SampleSearches()
    private val source = SearchSource(sample.source(), programmes = { query, _ ->
        asked += query.words
        if (isNoneFound) return@SearchSource FoundProgrammes(emptyList(), emptyList(), emptyList())
        FoundProgrammes(onAir = listOf(FoundProgramme(listOf(sample.channel(1)), sample.now - 1.hours, sample.now + 1.hours, "Le Journal")), past = emptyList(), coming = emptyList())
    }, history = searches.history)
    private var isNoneFound = false
    private var movies: SearchMovies? = null
    private var series: SearchMovies? = null
    private var isShown by mutableStateOf(true)
    private val none by lazy { runBlocking { getString(Res.string.search_none) } }
    private val loop = SceneLoop()
    private var nanos = 0L
    private val scene by lazy {
        ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) { UiAppTheme { if (isShown) SearchScreen(source, held, { _, _ -> }, { _, _, _ -> }, movies = movies, series = series) } }
    }

    @AfterTest
    fun stop() = scene.close()

    private fun frames(count: Int) = repeat(count) { Thread.sleep(20); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }

    private fun until(what: String, condition: () -> Boolean) {
        if (!comes({ frames(1) }, condition)) error("never: $what")
    }

    private fun type(text: String) = held.text.setTextAndPlaceCursorAtEnd(text)

    @Test
    fun theGuideIsLookedThroughOnceTheTextRestsAndNotAtEachLetter() {
        frames(20)
        for (typed in listOf("j", "jo", "jou", "jour")) { type(typed); frames(2) }
        until("found") { held.finds != null }
        assertEquals(listOf(listOf("jour")), asked.toList())
        assertEquals(listOf("Le Journal"), held.finds?.programmes?.map { it.programme.title })
    }

    @Test
    fun whatWasFoundIsWhereItWasLeftOnTheWayBack() {
        frames(20)
        type("chaine")
        until("found") { held.finds != null }
        frames(10)
        held.scroll.dispatchRawDelta(300f)
        frames(5)
        val left = held.scroll.firstVisibleItemIndex
        assertTrue(left > 0)
        isShown = false
        frames(5)
        isShown = true
        frames(40)
        assertEquals(left, held.scroll.firstVisibleItemIndex)
    }

    private fun saysNone() = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
        .any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == none } }

    @Test
    fun nothingFoundIsSaidOnceTheChannelsTheMoviesAndTheSeriesWereAllLookedThrough() {
        isNoneFound = true
        val ofMovies = CompletableDeferred<FoundMovies?>()
        val ofSeries = CompletableDeferred<FoundMovies?>()
        val next = CompletableDeferred<FoundMovies?>()
        movies = SearchMovies({ _, _ -> ofMovies.await() }, {}, {})
        series = SearchMovies({ query, _ -> if (query.words == listOf("zzzz")) ofSeries.await() else next.await() }, {}, {})
        frames(20)
        type("zzzz")
        until("the channels") { held.finds != null }
        frames(5)
        assertFalse(saysNone(), "the movies and the series are not read")
        ofMovies.complete(FoundMovies(emptyList()))
        frames(10)
        assertFalse(saysNone(), "the series are not")
        ofSeries.complete(null)
        until("none") { saysNone() }
        type("zzzzz")
        until("the channels again") { asked.last() == listOf("zzzzz") }
        frames(10)
        assertFalse(saysNone(), "what the series said was of another text")
        next.complete(FoundMovies(emptyList()))
        until("none again") { saysNone() }
    }

    private fun touchable(text: String) = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
        .firstOrNull { node -> SemanticsActions.OnClick in node.config && node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text } }

    private fun says(text: String) = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }.any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text } }

    private fun string(resource: StringResource) = runBlocking { getString(resource) }

    /** From its menu, as from the catalogue; a series goes in the lists of the series. */
    @Test
    fun aTitleFoundGoesAmongTheFavouritesOfItsKind() {
        val movie = MovieTitle("s", MovieEntry("1", "Zenith", null, "mkv"))
        val show = MovieTitle("s", MovieEntry("1", "Zephyr", null, ""))
        val ofMovies = SampleOwnTitles()
        val ofSeries = SampleOwnTitles()
        movies = SearchMovies({ _, _ -> FoundMovies(listOf(movie)) }, {}, {}, ofMovies)
        series = SearchMovies({ _, _ -> FoundMovies(listOf(show)) }, {}, {}, ofSeries)
        frames(20)
        type("ze")
        until("found") { touchable("Zephyr")?.config?.contains(SemanticsActions.OnLongClick) == true }
        touchable("Zephyr")!!.config[SemanticsActions.OnLongClick].action!!()
        val add = string(Res.string.menu_add_favourite)
        until("its menu") { touchable(add) != null }
        touchable(add)!!.config[SemanticsActions.OnClick].action!!()
        until("kept") { ofSeries.titles(OwnLine.Favourites) == listOf(show) }
        assertEquals(emptyList(), ofMovies.titles(OwnLine.Favourites))
        // It is kept at once, before the menu is drawn no more: the next one would be taken for it.
        until("its menu closes") { touchable(add) == null }

        ofMovies.end = GestureEnd.Failed
        touchable("Zenith")!!.config[SemanticsActions.OnLongClick].action!!()
        until("its menu") { touchable(add) != null }
        touchable(add)!!.config[SemanticsActions.OnClick].action!!()
        until("told") { says(string(Res.string.organize_failed)) }
        assertEquals(emptyList(), ofMovies.titles(OwnLine.Favourites))
    }

    /** One without lists, and one whose profile becomes a child's while its menu is open. */
    @Test
    fun aTitleFoundHasNoMenuForAViewerWithoutLists() {
        val movie = MovieTitle("s", MovieEntry("1", "Zenith", null, "mkv"))
        val lists = SampleOwnTitles()
        movies = SearchMovies({ _, _ -> FoundMovies(listOf(movie)) }, {}, {}, lists)
        frames(20)
        type("ze")
        until("found") { touchable("Zenith")?.config?.contains(SemanticsActions.OnLongClick) == true }
        touchable("Zenith")!!.config[SemanticsActions.OnLongClick].action!!()
        val add = string(Res.string.menu_add_favourite)
        until("its menu") { touchable(add) != null }
        lists.now.value = null
        until("gone") { touchable(add) == null && touchable("Zenith")?.config?.contains(SemanticsActions.OnLongClick) == false }
    }

    @Test
    fun whatWasFoundStaysUntilTheNextAnswerAndGoesWithTheText() {
        frames(20)
        type("jour")
        until("found") { held.finds != null }
        val before = held.finds
        type("journ")
        frames(3)
        assertEquals(before, held.finds, "nothing blinks between two letters")
        type("")
        until("gone") { held.finds == null }
        assertNull(held.finds)
    }

    private fun nodes() = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }

    private fun touch(text: String) = touchable(text)!!.config[SemanticsActions.OnClick].action!!()

    private fun named(name: String) = nodes().firstOrNull { name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    private val tooShort by lazy { string(Res.string.search_too_short) }

    @Test
    fun theLastSearchesAreThereWhileNothingIsTyped() {
        searches.kept.value = listOf("rugby", "météo")
        until("the searches") { touchable("rugby") != null && touchable("météo") != null }
        assertFalse(says(tooShort))
        type("r")
        until("the message") { says(tooShort) }
        assertNull(touchable("rugby"))
        type("")
        until("the searches again") { touchable("rugby") != null }
        searches.kept.value = emptyList()
        until("the message without any") { says(tooShort) }
        assertFalse(says(string(Res.string.search_recent)))
    }

    @Test
    fun whatIsOnlyTypedIsNoSearchAndItsEndMakesItOne() {
        frames(20)
        for (typed in listOf("jo", "jou", "jour")) { type(typed); frames(5) }
        until("found") { held.finds != null }
        assertEquals(emptyList(), searches.asked.toList())
        nodes().first { SemanticsActions.OnImeAction in it.config }.config[SemanticsActions.OnImeAction].action!!()
        assertEquals(listOf("add jour"), searches.asked.toList())
    }

    @Test
    fun openingWhatWasFoundMakesItASearch() {
        movies = SearchMovies({ _, _ -> FoundMovies(listOf(MovieTitle("s", MovieEntry("1", "Zenith", null, "mkv")))) }, {}, {})
        series = SearchMovies({ _, _ -> FoundMovies(listOf(MovieTitle("s", MovieEntry("1", "Zephyr", null, "")))) }, {}, {})
        frames(20)
        type("jour")
        for (found in listOf("Zenith", "Zephyr", "Le Journal")) {
            until(found) { touchable(found) != null }
            searches.asked.clear()
            touch(found)
            assertEquals(listOf("add jour"), searches.asked.toList(), found)
        }
        held.chosen = null
        type("chaine 7")
        until("the channel") { held.finds?.channels?.isNotEmpty() == true && held.findsOf == "chaine 7" }
        frames(5)
        searches.asked.clear()
        nodes().last { SemanticsActions.OnClick in it.config && it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { said -> "7" in said.text } }.config[SemanticsActions.OnClick].action!!()
        assertEquals(listOf("add chaine 7"), searches.asked.toList())
    }

    @Test
    fun aTouchRunsASearchAgain() {
        searches.kept.value = listOf("météo", "jour")
        until("the searches") { touchable("jour") != null }
        touch("jour")
        assertEquals("jour", held.text.text.toString())
        assertEquals(listOf("jour", "météo"), searches.kept.value, "it is the last one again")
        until("found") { touchable("Le Journal") != null }
        assertEquals(listOf("jour"), asked.last())
    }

    @Test
    fun theCrossTakesOneOutAndRunsNothing() {
        searches.kept.value = listOf("rugby", "météo")
        until("the searches") { touchable("rugby") != null }
        val cross = runBlocking { getString(Res.string.search_recent_remove_one, "rugby") }
        named(cross)!!.config[SemanticsActions.OnClick].action!!()
        until("gone") { touchable("rugby") == null }
        assertEquals(listOf("remove rugby"), searches.asked.toList())
        assertEquals("", held.text.text.toString())
        val told = "${string(Res.string.search_recent_removed)}, rugby"
        until("told") { named(told) != null }
    }

    @Test
    fun allGoOnceThatIsConfirmed() {
        searches.kept.value = listOf("rugby", "météo")
        until("the searches") { touchable(string(Res.string.search_recent_clear)) != null }
        touch(string(Res.string.search_recent_clear))
        until("the question") { says(string(Res.string.search_recent_clear_ask)) && touchable(string(Res.string.ask_cancel)) != null }
        touch(string(Res.string.ask_cancel))
        until("no question") { !says(string(Res.string.search_recent_clear_ask)) }
        assertEquals(emptyList(), searches.asked.toList())
        touch(string(Res.string.search_recent_clear))
        val yes = string(Res.string.settings_clear_recent_confirm)
        fun confirm() = nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { said -> said.text == yes } }
        until("the question again") { confirm() != null }
        confirm()!!.config[SemanticsActions.OnClick].action!!()
        assertEquals(listOf("clear"), searches.asked.toList())
        until("the message") { says(tooShort) }
    }
}
