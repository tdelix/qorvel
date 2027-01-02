package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.search.SearchMovies
import io.github.zimbrel.qorvel.ui.search.SearchSource
import io.github.zimbrel.qorvel.ui.toldByAnotherDevice
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The movies on the data of the apps, over a fictive panel. */
class MovieDataTest {
    private val support = TestAppData()
    private val data get() = support.data
    private val panel = MoviePanel()

    @AfterTest
    fun stop() {
        support.close()
        panel.close()
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun add(of: MoviePanel = panel, name: String = "Panel"): String {
        val resolved = of.source.resolve()
        return data.sources.await().add(name, resolved.addresses.single(), resolved.secrets)
    }

    private suspend fun viewer(): Viewer = data.viewers.id().let { checkNotNull(data.viewers.current.value) }

    private suspend fun movies(): MoviesSource = data.movieData.shownTo(viewer())

    private suspend fun MoviesSource.whole(): MoviesShown = shown.first { it.notice != MoviesNotice.LOADING && it.notice != MoviesNotice.COMING }

    private suspend fun MoviesSource.titles(first: Int? = null) = whole().categories.associate { it.name to inCategory(it, first, null).map(MovieTitle::title) }

    private suspend fun MoviesSource.one(title: String): MovieTitle = whole().categories.flatMap { inCategory(it, null, null) }.first { it.title == title }

    @Test
    fun theCatalogueIsReadOnceWhenItIsWatchedWithoutWhatIsForAdults() = test {
        add()
        assertEquals(emptyList(), panel.moviesAsked(), "nothing is asked before the movies are opened")
        assertEquals(mapOf("Action" to listOf("Alpha Road", "Beta Road"), "Drama" to listOf("Delta"), null to listOf("Epsilon")), movies().titles())
        assertEquals(mapOf("Action" to 1, "Drama" to 1, null to 1), movies().titles(first = 1).mapValues { it.value.size }, "the first ones of a category left out are not all of it")
        assertEquals(listOf("get_vod_categories", "get_vod_streams"), panel.moviesAsked())
    }

    /** Each profile has its own, for the movies and for the series apart; a catalogue that tells nothing is by name. */
    @Test
    fun theMoviesAreSortedAsTheViewerChose() = test {
        panel.answers["get_vod_streams"] = """[
            {"stream_id":1,"name":"Alpha (1999)","category_id":"21","container_extension":"mkv","added":"1600000000","rating":"5"},
            {"stream_id":2,"name":"Beta","category_id":"21","container_extension":"mkv","added":1700000000,"rating":0},
            {"stream_id":3,"name":"Gamma (2020)","category_id":"21","container_extension":"mkv","added":"1650000000","rating":8.5}]"""
        add()
        suspend fun names(sort: TitleSort?) = movies().let { source -> source.inCategory(source.whole().categories.first { it.name == "Action" }, null, sort).map { it.title.substringBefore(" (") } }
        assertEquals(listOf("Alpha", "Beta", "Gamma"), names(null))
        assertEquals(listOf("Beta", "Gamma", "Alpha"), names(TitleSort(TitleOrder.ADDED)))
        val sorting = checkNotNull(movies().sorting)
        assertEquals(ShownSort(TitleSort(TitleOrder.ADDED), TitleOrder.entries), sorting.shown.first())

        for ((sort, expected) in listOf(
            TitleSort(TitleOrder.NAME, isReversed = true) to listOf("Gamma", "Beta", "Alpha"),
            TitleSort(TitleOrder.RATING) to listOf("Gamma", "Alpha", "Beta"),
            TitleSort(TitleOrder.YEAR, isReversed = true) to listOf("Alpha", "Gamma", "Beta"),
            TitleSort(TitleOrder.PROVIDER) to listOf("Alpha", "Beta", "Gamma"),
        )) {
            assertTrue(sorting.choose(sort))
            assertEquals(sort, checkNotNull(movies().sorting).shown.first().inUse)
            assertEquals(expected, names(sort), "$sort")
        }
        val series = checkNotNull(data.seriesData.shownTo(viewer())?.titles?.sorting)
        assertEquals(TitleSort.BY_NAME, series.shown.first().inUse)

        val theirs = data.movieData.shownTo(viewer().let { it.copy(profile = it.profile.copy(id = "another")) })
        assertEquals(TitleSort(TitleOrder.ADDED), checkNotNull(theirs.sorting).shown.first().inUse)
        assertEquals(listOf("get_vod_categories", "get_vod_streams"), panel.moviesAsked(), "a sort asks nothing of the provider")
    }

    @Test
    fun theAdultOnesAreShownWithThePinAndAProfileWithAnAgeCapIsShownNone() = test {
        add()
        val id = data.viewers.id()
        val hidden = movies().one("Alpha Road").let { MovieTitle(it.sourceId, checkNotNull(data.movies.await().movie(it.sourceId, "2003"))) }
        assertFalse(data.movieData.isOrdinary(hidden))
        assertTrue(data.movieData.isOrdinary(movies().one("Delta")))
        assertFailsWith<MovieUnavailable> { data.movieData.player(viewer(), hidden.sourceId).itemOf(hidden.entry, 0) }

        val pass = assertNotNull(data.viewers.createPin(checkNotNull(Pin.of("1234"))).await())
        data.viewers.showAdults(pass)
        assertEquals(setOf("Action", "XXX", "Drama", null), movies().titles().keys)

        assertTrue(data.viewers.source.cap(id, 16, pass).await())
        val capped = movies()
        assertEquals(MoviesShown(emptyList(), MoviesNotice.EMPTY), capped.shown.first())
        assertNull(capped.finder()(checkNotNull(SearchQuery.of("road")), 20))
        assertFailsWith<MovieUnavailable> { data.movieData.player(viewer(), hidden.sourceId).itemOf(hidden.entry, 0) }
    }

    @Test
    fun aListHasNoMoviesAndSeveralPanelsAreNamed() = test {
        assertEquals(MoviesShown(emptyList(), MoviesNotice.UNSUPPORTED), movies().shown.first())
        data.sources.await().add("List", null, SourceSecrets.M3u("http://list.invalid/a.m3u"))
        assertEquals(MoviesShown(emptyList(), MoviesNotice.UNSUPPORTED), movies().shown.first())
        MoviePanel().use { other ->
            add()
            assertEquals(setOf<String?>(null), movies().whole().categories.map { it.source }.toSet())
            add(other, "Other")
            assertEquals(setOf<String?>("Panel", "Other"), movies().whole().categories.map { it.source }.toSet())
        }
    }

    @Test
    fun whatCannotBeReadSaysSo() = test {
        add()
        panel.answers["get_vod_streams"] = null
        assertEquals(MoviesNotice.FAILED, movies().whole().notice)
    }

    @Test
    fun nothingIsAskedWhileSomethingPlays() = test {
        add()
        val playing = launch(start = CoroutineStart.UNDISPATCHED) { data.whilePlaying() }
        val read = async { movies().whole() }
        delay(500)
        assertEquals(emptyList(), panel.moviesAsked())
        playing.cancel()
        assertNull(read.await().notice)
    }

    /** The connection of a channel, as an engine holds it, on a server slow to close it. */
    private fun openStream(): () -> Unit = data.streamGate.ticket().let { ticket -> data.streamGate.enter(ticket); { data.streamGate.leave(ticket) } }

    @Test
    fun nothingIsAskedWhileTheStreamBeforeCloses() = test {
        add()
        val close = openStream()
        val playing = launch(start = CoroutineStart.UNDISPATCHED) { data.whilePlaying() }
        playing.cancel()
        val read = async { movies().whole() }
        delay(1_000)
        assertEquals(emptyList(), panel.asked.toList(), "beside the stream")
        assertFalse(read.isCompleted)
        close()
        assertNull(read.await().notice)
    }

    @Test
    fun beyondTheWaitTheScreenIsToldAndNothingIsAskedUntilItAsksAgain() = test {
        add()
        val close = openStream()
        assertEquals(MoviesNotice.FAILED, movies().whole().notice)
        assertEquals(emptyList(), panel.moviesAsked())
        close()
        val source = movies()
        val movie = source.one("Alpha Road")

        val closeAgain = openStream()
        assertNull(source.detailsOf(movie))
        assertFalse("get_vod_info" in panel.asked)
        closeAgain()
        assertEquals("A fictive story.", source.detailsOf(movie)?.summary, "no rest for what was not sent")
    }

    @Test
    fun theDetailsAreAskedOnceForAMovieAndTellNothingWhereTheProviderDoesNot() = test {
        add()
        val source = movies()
        val movie = source.one("Alpha Road")
        val told = assertNotNull(source.detailsOf(movie))
        assertEquals("A fictive story.", told.summary)
        assertEquals(112.minutes, told.duration)
        assertEquals(2019, told.year)
        source.detailsOf(movie)
        assertEquals(1, panel.asked.count { it == "get_vod_info" })
        assertEquals(6_720_000L, data.movieData.player(viewer(), movie.sourceId).announcedOf(movie.entry), "known without a request")
        assertEquals(1, panel.asked.count { it == "get_vod_info" })
    }

    @Test
    fun aMovieAnotherDeviceJustStoppedIsKnownByItsNameAndIsToBeAskedAbout() = test {
        add()
        val movie = movies().one("Alpha Road")
        val player = data.playerOf(viewer(), movie)
        player.keep(movie.entry, 1_500_000, 6_720_000)
        assertEquals(listOf(null, null), listOf(movies().begun.first().single().resume.stoppedOn, player.elsewhere(movie.entry)))
        val at = checkNotNull(player.resumeOf(movie.entry)).updatedAt
        toldByAnotherDevice(data, SharedRecord.Resume(viewer().profile.id, ResumeTarget.Movie(movie.sourceId, movie.entry.key)), at, "Salon")
        assertEquals(listOf("Salon", "Salon"), listOf(movies().begun.first().single().resume.stoppedOn, player.elsewhere(movie.entry)?.stoppedOn))
    }

    @Test
    fun whereAnotherDeviceLeftAMovieIsToldUntilItIsOpenedAgainOrEnds() = test {
        add()
        val movie = movies().one("Alpha Road")
        val player = data.playerOf(viewer(), movie)
        val late = MovieResume(2_700_000, 6_720_000, 5, "Salon")
        suspend fun missed(of: MovieTitle = movie) = movies().missed(of).first()
        assertNull(missed())
        player.opened(movie.entry, late)
        assertEquals(late, missed())
        assertNull(missed(movies().one("Beta Road")))
        player.opened(movie.entry, null)
        assertNull(missed(), "it was there to be chosen")
        player.opened(movie.entry, late)
        player.seen(movie.entry)
        assertNull(missed(), "it was seen to its end")
    }

    @Test
    fun aMovieIsFoundByItsNameWithoutARequestAndNotOneThatIsHidden() = test {
        add()
        val query = checkNotNull(SearchQuery.of("road"))
        assertEquals(FoundMovies(emptyList(), isRead = false), movies().finder()(query, 20), "never read")
        movies().whole()
        val asked = panel.asked.size
        assertEquals(listOf("Alpha Road", "Beta Road"), assertNotNull(movies().finder()(query, 20)).movies.map { it.title }.sorted())
        assertEquals(asked, panel.asked.size)
    }

    /** The one text there is to look for them. */
    @Test
    fun theSearchOfTheAppFindsThemByAccentsByYearAndByTheDozenButNotThoseOfAHiddenCategory() = test {
        val id = add()
        panel.answers["get_vod_streams"] = (1..45).joinToString(",", "[", """,{"stream_id":2003,"name":"Night Road","category_id":"22","container_extension":"mp4"},{"stream_id":2005,"name":"La Dernière Écluse (1987)","category_id":"23","container_extension":"mp4"}]""") {
            """{"stream_id":${3000 + it},"name":"Alpha Road $it","category_id":"21","container_extension":"mkv"}"""
        }
        movies().whole()
        val asked = panel.asked.size
        suspend fun found(text: String) = SearchMovies(movies().finder(), {}, {}).find(text)?.movies.orEmpty().map { it.title }
        assertEquals(45, found("road").size, "all but the adult one")
        assertNotNull(SearchSource(data).lists.first { it != null }, "its screen opens without a channel too")
        for (typed in listOf("ecluse", "ÉCLUSE", "1987", "derniere 1987")) assertEquals(1, found(typed).size, typed)
        assertEquals(asked, panel.asked.size)
        val hidden = data.overlayEditor.await().profile(data.profileId()).hide(mapOf(TitleCategory(TitleKind.MOVIES, id, "23") to "Drama"))
        assertTrue(hidden is HlcResult.Issued, "$hidden")
        assertEquals(emptyList(), found("ecluse"))
    }

    @Test
    fun whereAMovieWasStoppedComesBackFirstAndGoesWithItsEnd() = test {
        val id = add()
        val source = movies()
        val alpha = source.one("Alpha Road")
        val delta = source.one("Delta")
        val player = data.movieData.player(viewer(), id)
        player.keep(alpha.entry, 600_000, 6_720_000)
        delay(5)
        player.keep(delta.entry, 1_200_000, null)
        assertEquals(listOf("Delta", "Alpha Road"), source.begun.first().map { it.movie.title })
        assertEquals(600_000L, source.begun.first().last().resume.positionMs)
        player.seen(delta.entry)
        assertEquals(listOf("Alpha Road"), source.begun.first { it.size == 1 }.map { it.movie.title })
    }

    @Test
    fun whatIsWatchedIsNamedForTheOtherDevices() = test {
        val id = add()
        val alpha = movies().one("Alpha Road")
        val delta = movies().one("Delta")
        suspend fun named(movie: MovieTitle) = data.database.await().overlayFieldQueries.selectField("movie_meta/$id/${movie.entry.key}", "delivered_name").executeAsOneOrNull()?.value_text != null
        val player = data.movieData.player(viewer(), id)
        player.keep(alpha.entry, 600_000, 6_720_000)
        assertEquals(listOf(true, false), listOf(named(alpha), named(delta)))
        player.seen(delta.entry)
        assertEquals(true, named(delta))
    }

    @Test
    fun theAddressIsComposedOnceTheRefreshesHaveGivenWay() = test {
        val id = add()
        val movie = movies().one("Alpha Road")
        val player = data.movieData.player(viewer(), id)
        val item = async { player.itemOf(movie.entry, 90_000) }
        delay(300)
        assertFalse(item.isCompleted, "not before what plays has the connections")
        val playing = launch { data.whilePlaying() }
        val prepared = item.await()
        assertTrue(prepared.url.endsWith("/2001.mkv"))
        assertEquals(90_000L, prepared.startMs)
        assertTrue(prepared.isRecording && prepared.isMovable)
        playing.cancel()
    }

    @Test
    fun aRefreshTheViewerAsksForHasTheMoviesReadAgain() = test {
        val id = add()
        movies().whole()
        data.sourceManager.refreshSource(id, null).await()
        assertEquals(MoviesHeld.Whole(null), data.movies.await().held(id))
    }

    @Test
    fun theNoticeTellsWhatIsMissing() {
        val whole = CatalogueState(MoviesHeld.Whole(Instant.fromEpochMilliseconds(0)), MoviesLoad.LOADED)
        fun reading(held: MoviesHeld) = CatalogueState(held, end = null)
        fun failed(held: MoviesHeld) = CatalogueState(held, MoviesLoad.FAILED)
        assertEquals(MoviesNotice.LOADING, noticeOf(listOf(reading(MoviesHeld.Nothing)), isAnyShown = false))
        assertEquals(MoviesNotice.COMING, noticeOf(listOf(whole, reading(MoviesHeld.Part)), isAnyShown = true))
        assertNull(noticeOf(listOf(reading(whole.held)), isAnyShown = true), "one that is whole is read again without a word")
        assertNull(noticeOf(listOf(failed(whole.held)), isAnyShown = true))
        assertEquals(MoviesNotice.FAILED, noticeOf(listOf(failed(MoviesHeld.Nothing)), isAnyShown = false))
        assertEquals(MoviesNotice.REST_FAILED, noticeOf(listOf(whole, failed(MoviesHeld.Nothing)), isAnyShown = true))
        assertEquals(MoviesNotice.EMPTY, noticeOf(listOf(whole), isAnyShown = false))
        assertEquals(MoviesNotice.UNSUPPORTED, noticeOf(listOf(CatalogueState(MoviesHeld.Nothing, MoviesLoad.UNSUPPORTED)), isAnyShown = false))
    }
}
