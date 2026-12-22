package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.sources.SourcePlaybacks
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The catalogue is asked of the provider once for the session, one request then the other, and where a movie stopped is kept for each profile. */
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

    private fun serveMovies() {
        app.serveXtream()
        app.answer(categories, """[{"category_id":"21","category_name":"Action"}]""")
        app.answer(streams, """[{"stream_id":2001,"name":"Fictive Film","category_id":"21","container_extension":"mkv"}]""")
    }

    @Test
    fun theCatalogueIsAskedCategoriesThenMoviesOnceAndNotAgainInTheSession() = runBlocking<Unit> {
        serveMovies()
        val graph = app.start()
        val (id, playbacks) = graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        app.routes()

        assertEquals(MoviesLoad.LOADED, graph.loadMovies(playbacks, id))
        assertEquals(listOf(categories, streams), app.routes().filter { "get_vod" in it })
        assertEquals(listOf("Action"), graph.movies.await().categories(id).map { it.name })
        assertEquals(listOf("Fictive Film"), graph.movies.await().movies(id, "21").map { it.name })

        assertEquals(MoviesLoad.LOADED, graph.loadMovies(playbacks, id))
        assertEquals(emptyList<String>(), app.routes().filter { "get_vod" in it })
    }

    @Test
    fun aFailureKeepsTheCatalogueOfBeforeAndTheNextAskTriesAgain() = runBlocking<Unit> {
        serveMovies()
        val graph = app.start()
        val (id, playbacks) = graph.open(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        // The catalogue a former session left.
        graph.movies.await().write(id, listOf(ReadCategory("21", "Action", 0)), flowOf(ReadMovie("1999", "Old Film", "21", null, "mkv")))
        app.answer(streams, "{\"user_info\":{\"auth\":0}}")

        assertEquals(MoviesLoad.FAILED, graph.loadMovies(playbacks, id))
        assertEquals(listOf("Old Film"), graph.movies.await().movies(id, "21").map { it.name })

        app.answer(streams, """[{"stream_id":2002,"name":"Second","category_id":"21","container_extension":"mp4"}]""")
        assertEquals(MoviesLoad.LOADED, graph.loadMovies(playbacks, id))
        assertEquals(listOf("Second"), graph.movies.await().movies(id, "21").map { it.name })
    }

    @Test
    fun aSourceWithoutMoviesIsToldSoWithoutARequest() = runBlocking<Unit> {
        app.answer("/list.m3u", "#EXTM3U\n#EXTINF:-1,Alpha\nhttp://stream.invalid/1\n")
        val graph = app.start()
        val (id, playbacks) = graph.open(SourceEntry.M3u(app.address("/list.m3u")))
        app.routes()

        assertEquals(MoviesLoad.UNSUPPORTED, graph.loadMovies(playbacks, id))
        assertEquals(emptyList<String>(), app.routes())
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
        graph.forgetMovieResume(profile, id, "2001")
        assertNull(graph.movieResume(profile, id, "2001"))
    }
}
