package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the search finds in a catalogue that is there, as the screen of the movies would show it, and that nothing is asked of anyone for it. */
@RunWith(RobolectricTestRunner::class)
class CatalogueSearchTest {

    @get:Rule
    val app = SourceTestApp()

    private var time = Instant.parse("2026-07-10T18:41:00Z")
    private val graph by lazy {
        app.clock = object : Clock { override fun now() = time }
        app.start()
    }
    private val source by lazy {
        runBlocking { SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD).resolve().let { graph.sources.await().add("Fictive", it.addresses.single(), it.secrets) } }
    }
    private var isRestricted = false
    private var showsAdults = false
    private var hasTitles = true
    private var arrangement = CategoryArrangement()
    private val kept = object : CatalogueSearch.Store {
        override suspend fun held() = graph.movies.await().held(source)
        override suspend fun categories() = graph.movies.await().categories(source)
        override suspend fun names() = graph.movies.await().names(source)
        override suspend fun find(names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean) = graph.movies.await().find(source, names, query, count, isShown)
    }
    private val search by lazy {
        CatalogueSearch(kept, { hasTitles }, { arrangement }) { MovieShelf(isRestricted, showsAdults, AdultDetector(ClassifyDictionaries.bundled.adult)) }
    }

    private suspend fun store(vararg movies: Pair<String, String?>) {
        val categories = listOf(ReadCategory("21", "Action", 0), ReadCategory("99", "XXX", 1))
        graph.movies.await().write(source, categories, movies.mapIndexed { index, (name, category) -> ReadMovie("$index", name, category, null, "mkv") }.asFlow())
    }

    private suspend fun find(text: String, count: Int = 50) = search.find(checkNotNull(SearchQuery.of(text)), count)

    private suspend fun titles(text: String) = find(text)?.movies?.map { it.movie.name }

    @Test
    fun aCatalogueNeverReadIsToldSo() = runBlocking {
        assertEquals(MoviesFound(emptyList(), isRead = false), find("film"))
        store("Film un" to "21")
        assertEquals("once it is there", listOf("Film un"), titles("film"))
        assertEquals("one that was read holds none of that name", MoviesFound(emptyList()), find("rien"))
    }

    /** Hidden or shown again while the search is open: the names it keeps are those of every category. */
    @Test
    fun nothingIsFoundInACategoryTheProfileHid() = runBlocking {
        store("Film un" to "21", "Film deux" to null, "Film trois" to "22")
        assertEquals(setOf("Film un", "Film deux", "Film trois"), titles("film")?.toSet())
        arrangement = CategoryArrangement(hidden = setOf("21"))
        assertEquals(setOf("Film deux", "Film trois"), titles("film")?.toSet())
        assertEquals("as many as asked for of the others", 2, find("film", 2)?.movies?.size)
        arrangement = CategoryArrangement()
        assertEquals(3, titles("film")?.size)
    }

    @Test
    fun aMovieComesWithTheNameOfItsCategory() = runBlocking {
        store("Film un" to "21", "Film deux" to null, "Film trois" to "gone")
        assertEquals(mapOf("Film un" to "Action", "Film deux" to null, "Film trois" to null), find("film")?.movies?.associate { it.movie.name to it.category })
    }

    /** Neither a movie of an adult category nor an adult title, and none that takes the place of another one: as on the screen of the movies. */
    @Test
    fun theAdultMoviesAreFoundOnlyOnceTheyAreShown() = runBlocking {
        store("Film A" to "99", "Film XXX" to "21", "Film Z" to "21")
        assertEquals(listOf("Film Z"), find("film", count = 1)?.movies?.map { it.movie.name })
        assertEquals(emptyList<String>(), titles("xxx"))
        showsAdults = true
        assertEquals(listOf("Film A", "Film XXX", "Film Z"), titles("film"))
        showsAdults = false
        assertEquals("hidden again", listOf("Film Z"), titles("film"))
    }

    @Test
    fun aProfileThatIsShownNoneAndASourceThatHasNoneFindNothingAtAll() = runBlocking {
        store("Film un" to "21")
        isRestricted = true
        assertFalse(search.isThere())
        assertNull(find("film"))
        isRestricted = false
        hasTitles = false
        assertFalse(search.isThere())
        assertNull(find("film"))
    }

    /** The names are kept from one search to the next, but not over another catalogue. */
    @Test
    fun aCatalogueReadAgainMeanwhileIsTheOneLookedThrough() = runBlocking {
        store("Film un" to "21")
        search.prepare()
        assertEquals(listOf("Film un"), titles("film"))
        time += 1.days
        store("Film neuf" to "21")
        assertEquals(listOf("Film neuf"), titles("film"))
    }
}
