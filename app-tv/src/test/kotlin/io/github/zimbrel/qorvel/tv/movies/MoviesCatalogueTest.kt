package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.TitleFacts
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.series.seriesTitles
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourcePlaybacks
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The catalogue is asked of the provider once a day, one request then the other, and where a movie stopped is kept for each profile. */
@RunWith(RobolectricTestRunner::class)
class MoviesCatalogueTest {

    @get:Rule
    val app = SourceTestApp()

    private val categories = "/panel/player_api.php#get_vod_categories"
    private val streams = "/panel/player_api.php#get_vod_streams"

    private suspend fun AppGraph.open(entry: SourceEntry): Pair<String, SourcePlaybacks> {
        val resolved = entry.resolve()
        val id = sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets)
        sourceFlow.start("")
        val watching = withTimeout(TIMEOUT_MS) { sourceFlow.state.first { it is SourceState.Watching } } as SourceState.Watching
        return id to watching.playbacks
    }

    /** Until the read that [id] needs is over. */
    private suspend fun AppGraph.read(id: String, playbacks: SourcePlaybacks): MoviesLoad? = withTimeout(TIMEOUT_MS) {
        movieCatalogues.watch(id) { playbacks.loadMovies(id, it) }.first { !it.isReading }.end
    }

    private suspend fun AppGraph.titles(id: String) = movies.await().movies(id, "21").movies.map { it.name }

    private fun serveMovies() {
        app.serveXtream()
        app.answer(categories, """[{"category_id":"21","category_name":"Action"}]""")
        app.answer(streams, """[{"stream_id":2001,"name":"Fictive Film","category_id":"21","container_extension":"mkv"}]""")
    }

    private fun askedOfTheMovies() = app.routes().filter { "get_vod" in it }

    @Test
    fun theCatalogueIsAskedCategoriesThenMoviesOnceAndNotAgainTheSameDay() = runBlocking<Unit> {
        serveMovies()
        val graph = app.start()
        val (id, playbacks) = graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        app.routes()

        assertEquals(MoviesLoad.LOADED, graph.read(id, playbacks))
        assertEquals(listOf(categories, streams), askedOfTheMovies())
        assertEquals(listOf("Action"), graph.movies.await().categories(id).map { it.name })
        assertEquals(listOf("Fictive Film"), graph.titles(id))

        assertEquals(MoviesLoad.LOADED, graph.read(id, playbacks))
        assertEquals(emptyList<String>(), askedOfTheMovies())
    }

    /** The refresh the settings offer for a source is that of its movies too, asked for as they are opened. */
    @Test
    fun theSourceRefreshedByHandHasItsMoviesAskedForAgain() = runBlocking<Unit> {
        serveMovies()
        val graph = app.start()
        val (id, playbacks) = graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        graph.read(id, playbacks)
        assertEquals(SettingEnd.DONE, graph.sourceManager.refreshSource(id, null).await())
        assertEquals(listOf(categories, streams), askedOfTheMovies())

        graph.read(id, playbacks)
        assertEquals(listOf(categories, streams), askedOfTheMovies())
    }

    @Test
    fun aFailureKeepsTheCatalogueOfBeforeAndTheNextAskTriesAgain() = runBlocking<Unit> {
        serveMovies()
        val graph = app.start()
        val (id, playbacks) = graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        graph.movies.await().write(id, listOf(ReadCategory("21", "Action", 0)), flowOf(ReadMovie("1999", "Old Film", "21", null, "mkv")))
        graph.movies.await().expire(id)
        app.answer(streams, "{\"user_info\":{\"auth\":0}}")

        assertEquals(MoviesLoad.FAILED, graph.read(id, playbacks))
        assertEquals(listOf("Old Film"), graph.titles(id))

        app.answer(streams, """[{"stream_id":2002,"name":"Second","category_id":"21","container_extension":"mp4"}]""")
        assertEquals(MoviesLoad.LOADED, graph.read(id, playbacks))
        assertEquals(listOf("Second"), graph.titles(id))
    }

    @Test
    fun aSourceWithoutMoviesIsToldSoWithoutARequest() = runBlocking<Unit> {
        app.answer("/list.m3u", "#EXTM3U\n#EXTINF:-1,Alpha\nhttp://stream.invalid/1\n")
        val graph = app.start()
        val (id, playbacks) = graph.open(SourceEntry.M3u(app.address("/list.m3u")))
        app.routes()

        assertEquals(MoviesLoad.UNSUPPORTED, graph.read(id, playbacks))
        assertEquals(emptyList<String>(), app.routes())
    }

    /** What the screen is given of a list while it fills: neither an adult title nor a movie of an adult category, first ones or all. */
    @Test
    fun noAdultMovieIsGivenToTheScreenEvenWhileTheCatalogueFills() = runBlocking<Unit> {
        serveMovies()
        val graph = app.start()
        val (id, _) = graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        val source = moviesSource(graph, graph.sourceFlow.state.value as SourceState.Watching, graph.profile.first { it != null }!!, "None")
        val looks = mutableListOf<List<String>>()
        suspend fun look() {
            looks += source.categories().map { it.name }
            for (key in listOf("21", "22", null)) for (onlyFirst in listOf(true, false)) looks += source.inCategory(key, onlyFirst).toList().flatMap { page -> page.movies.map { it.name } }
        }
        graph.movies.await().write(id, listOf(ReadCategory("21", "Action", 0), ReadCategory("22", "XXX", 1)), flow {
            repeat(120) { emit(ReadMovie("a$it", "XXX Film $it", "21", null, "mkv")) }
            repeat(400) { emit(ReadMovie("z$it", "Film $it", if (it % 2 == 0) "21" else "22", null, "mkv")) }
            look()
            repeat(500) { emit(ReadMovie("n$it", "XXX Film", null, null, "mkv")) }
            look()
        })
        look()

        assertEquals(emptyList<String>(), looks.flatten().filter { "XXX" in it })
        assertEquals(listOf(listOf("Action")), looks.filter { "Action" in it }.distinct())
        assertTrue("the others are there", "Film 0" in looks.flatten())
        assertFalse("of an adult category", "Film 1" in looks.flatten())
    }

    /** For the movies and for the series apart, and for each profile; the line of those of no category is there whatever the sort. */
    @Test
    fun theTitlesAreGivenAsTheProfileHasThemSorted() = runBlocking<Unit> {
        serveMovies()
        val graph = app.start()
        val (id, _) = graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        val profile = graph.profile.first { it != null }!!
        val watching = graph.sourceFlow.state.value as SourceState.Watching
        val movies = (1..100).map { ReadMovie("$it", "Film ${1000 + it}", "21".takeIf { _ -> it <= 80 }, null, "mkv", TitleFacts(Instant.fromEpochSeconds(1_600_000_000L + it), year = 2020 - it % 90)) }
        graph.movies.await().write(id, listOf(ReadCategory("21", "Action", 0)), movies.asFlow())

        val source = moviesSource(graph, watching, profile, "None")
        val sorting = checkNotNull(source.sorting)
        assertEquals(ShownSort(TitleSort(TitleOrder.ADDED), TitleOrder.entries - TitleOrder.RATING), sorting.shown.first())
        assertEquals(listOf("Action", "None"), source.categories().map { it.name })
        val pages = source.inCategory("21", false).toList()
        assertEquals(listOf(60 to false, 80 to true), pages.map { it.movies.size to it.isWhole })
        assertEquals(listOf("80", "80"), pages.map { it.movies.first().key })
        assertEquals(setOf<TitleSort?>(TitleSort(TitleOrder.ADDED)), pages.map { it.sort }.toSet())

        val chosen = TitleSort(TitleOrder.YEAR)
        assertTrue(sorting.choose(chosen))
        assertEquals(chosen, sorting.shown.first().inUse)
        assertEquals(chosen to "1", source.inCategory("21", true).first().let { it.sort to it.movies.first().key })
        assertEquals(TitleSort.BY_NAME, checkNotNull(seriesTitles(graph, watching, profile, "None").sorting).shown.first().inUse)
        assertEquals(TitleSort(TitleOrder.ADDED), checkNotNull(moviesSource(graph, watching, profile.copy(id = "another"), "None").sorting).shown.first().inUse)
        assertNull(moviesSource(graph, watching, profile.copy(isChild = true), "None").sorting)
    }

    /** Those of the profile and of the source alone, the last one first, without what is not shown nor what is gone from the catalogue. */
    @Test
    fun theMoviesBegunAreThoseTheProfileIsShown() = runBlocking<Unit> {
        serveMovies()
        val graph = app.start()
        val (id, _) = graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        val profile = graph.profile.first { it != null }!!
        val watching = graph.sourceFlow.state.value as SourceState.Watching
        val movies = listOf("1" to "Film 1", "2" to "XXX Film", "3" to "Film 3").map { (key, name) -> ReadMovie(key, name, "21", "http://poster.invalid/$key.jpg", "mkv") }
        graph.movies.await().write(id, listOf(ReadCategory("21", "Action", 0)), movies.asFlow())
        for (key in listOf("1", "2", "gone", "3")) graph.keepMovieResume(profile.id, id, key, 90_000, 7_200_000).also { delay(2) }

        val source = moviesSource(graph, watching, profile, "None")
        assertEquals(listOf("Film 3", "Film 1"), source.begun.first().map { it.movie.name })
        assertEquals(Logo.of("http://poster.invalid/3.jpg"), source.posters.addressOf(source.begun.first().first().movie))
        graph.keepMovieSeen(profile.id, id, "3")
        assertEquals(listOf("Film 1"), source.begun.first().map { it.movie.name })

        val child = moviesSource(graph, watching, profile.copy(isChild = true), "None")
        assertEquals(emptyList<BegunMovie>(), child.begun.first())
        assertNull(child.posters.addressOf(source.begun.first().single().movie))
    }

    @Test
    fun whereAMovieStoppedIsKeptForTheProfileThatWatchedItAndForgottenOnDemand() = runBlocking<Unit> {
        serveMovies()
        val graph = app.start()
        val (id, _) = graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        val profile = graph.profile.first { it != null }!!.id

        assertNull(graph.movieResume(profile, id, "2001"))
        graph.keepMovieResume(profile, id, "2001", 90_000, 7_200_000)
        assertEquals(90_000L, graph.movieResume(profile, id, "2001")?.positionMs)
        assertNull(graph.movieResume("another", id, "2001"))
        graph.keepMovieSeen(profile, id, "2001")
        assertNull(graph.movieResume(profile, id, "2001"))
    }
}
