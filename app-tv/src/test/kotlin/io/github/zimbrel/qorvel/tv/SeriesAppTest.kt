package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadSeries
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_TAG
import io.github.zimbrel.qorvel.tv.series.seriesSearch
import io.github.zimbrel.qorvel.tv.series.seriesTitles
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The series reached from the rail, over the whole app, with a fictive Xtream panel. */
@OptIn(ExperimentalTestApi::class)
class SeriesAppTest : ProfilesAppTest() {

    private fun open() {
        graph = app.start()
        app.serveXtream()
        app.answer("/panel/player_api.php#get_series_categories", """[{"category_id":"31","category_name":"Policiers"},{"category_id":"32","category_name":"Drames"}]""")
        app.answer(
            "/panel/player_api.php#get_series",
            """[{"series_id":3001,"name":"FR - Fictive Series","category_id":"31","cover":"http://images.invalid/1.jpg","plot":"Du catalogue."},{"series_id":3002,"name":"Autre Série","category_id":"32"}]""",
        )
        app.answer(EPISODES, """{"info":{"plot":"Venu avec les épisodes."},"episodes":{"1":[{"id":"4001","episode_num":1,"title":"Fictive Series - S01E01 - Le premier","container_extension":"mkv","season":1,"info":{"movie_image":"http://image.invalid/4001.jpg"}}]}}""")
        runBlocking {
            val resolved = SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD).resolve()
            val id = graph.sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets)
            graph.importer.await().import(id)
        }
        show()
        awaitCursor("Gamma")
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitOnTheRail(entry: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(entry) and hasAnyAncestor(hasTestTag(RAIL_TAG)), TIMEOUT_MS)

    private fun toTheSeries() {
        toTheRail()
        press(Remote.DOWN, Remote.DOWN)
        awaitOnTheRail("Séries")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SERIES_TAG) }
    }

    private fun asked() = app.routes().filter { "get_series" in it }.map { it.substringAfter('#') }

    /** The catalogue once a day, the episodes of the series opened alone, once a day too. */
    @Test
    fun theSeriesAreReadOnceAndTheEpisodesOfTheOneThatOpens() {
        open()
        app.routes()
        toTheSeries()
        await("Fictive Series")
        assertEquals(listOf("get_series_categories", "get_series"), asked())
        press(Remote.DOWN)
        await("Autre Série")
        press(Remote.UP)
        await("Fictive Series")
        press(Remote.RIGHT)
        awaitFocus("Fictive Series")
        await("Du catalogue.")
        assertEquals(emptyList<String>(), asked())
        press(Remote.OK)
        awaitFocus("Lire S1 E1")
        assertEquals(listOf("get_series_info"), asked())
        await("Venu avec les épisodes.")
        press(Remote.DOWN, Remote.OK)
        awaitFocus("Le premier")
        back()
        awaitFocus("Épisodes")
        back()
        awaitFocus("Fictive Series")
        press(Remote.OK)
        awaitFocus("Lire S1 E1")
        await("Venu avec les épisodes.")
        back()
        awaitFocus("Fictive Series")
        back()
        awaitFocus("Policiers")
        back()
        awaitOnTheRail("Séries")
        fromTheRailToTheList()
        awaitCursor("Gamma")
        toTheSeries()
        await("Fictive Series")
        assertEquals(emptyList<String>(), asked())
    }

    /** A request refused is not made again by itself: it waits for the viewer. */
    @Test
    fun episodesThatFailAreAskedForAgainByTheViewerAlone() {
        open()
        app.answer(EPISODES, "[")
        toTheSeries()
        await("Fictive Series")
        press(Remote.RIGHT)
        awaitFocus("Fictive Series")
        app.routes()
        press(Remote.OK)
        awaitFocus("Réessayer")
        await("Du catalogue.")
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForIdle()
        assertEquals(listOf("get_series_info"), asked())
        app.answer(EPISODES, """{"episodes":{"1":[{"id":"4001","episode_num":1,"title":"Le premier","container_extension":"mkv","season":1}]}}""")
        press(Remote.OK)
        awaitFocus("Lire S1 E1")
        assertEquals(listOf("get_series_info"), asked())
    }

    /** Once, then not for a while, whatever is opened again. */
    @Test
    fun episodesThatFailTwiceAreLeftAloneForAWhile() {
        open()
        app.answer(EPISODES, "[")
        toTheSeries()
        await("Fictive Series")
        press(Remote.RIGHT)
        awaitFocus("Fictive Series")
        app.routes()
        press(Remote.OK)
        awaitFocus("Réessayer")
        back()
        awaitFocus("Fictive Series")
        press(Remote.OK)
        awaitFocus("Réessayer")
        assertEquals(listOf("get_series_info"), asked())
        press(Remote.OK)
        await(WAIT)
        assertEquals(listOf("get_series_info"), asked())
        back()
        awaitFocus("Fictive Series")
        press(Remote.OK)
        await(WAIT)
        assertEquals(emptyList<String>(), asked())
    }

    /** The account given again may be what was wrong: its series are asked for at once. */
    @Test
    fun anAccountGivenAgainForgetsWhatFailed() {
        open()
        runBlocking {
            titles().catalogue.first { !it.isReading }
            app.answer(EPISODES, "[")
            for (again in listOf(false, true)) assertTrue(titles().episodes(FICTIVE, again).first { !it.isReading }.hasFailed)
            app.answer(EPISODES, ONE_EPISODE)
            assertTrue(titles().episodes(FICTIVE, false).first { !it.isReading }.mustWait)

            graph.sourceFlow.renew((graph.sourceFlow.state.value as SourceState.Watching).source.id)
            val form = (graph.sourceFlow.state.first { it is SourceState.Editing && it.progress == null } as SourceState.Editing).form
            form[SourceField.USERNAME].edit { replace(0, length, USER) }
            form[SourceField.PASSWORD].edit { replace(0, length, PASSWORD) }
            graph.sourceFlow.submit()
            graph.sourceFlow.state.first { it is SourceState.Watching }
            assertEquals(listOf("4001"), titles().episodes(FICTIVE, false).first { !it.isReading }.episodes?.map { it.key })
        }
    }

    /** As a source whose reading is changed from the screen of the sources. */
    @Test
    fun aSourceReadOtherwiseForgetsWhatFailed() {
        open()
        runBlocking {
            titles().catalogue.first { !it.isReading }
            app.answer(EPISODES, "[")
            assertTrue(titles().episodes(FICTIVE, false).first { !it.isReading }.hasFailed)
            app.answer(EPISODES, ONE_EPISODE)
            val source = (graph.sourceFlow.state.value as SourceState.Watching).source.id
            assertEquals(SettingEnd.DONE, graph.sourceManager.changeSource(source, SourceChange.Offset(30), pass = null).await())
            assertEquals(listOf("4001"), titles().episodes(FICTIVE, false).first { !it.isReading }.episodes?.map { it.key })
        }
    }

    /** Refused one series, the provider is left alone for the others, until the viewer asks for one. */
    @Test
    fun anotherSeriesIsAskedForAtTheKeyOfTheViewer() {
        open()
        runBlocking {
            titles().catalogue.first { !it.isReading }
            app.answer(EPISODES) { MockResponse(code = 403) }
            assertTrue(titles().episodes(FICTIVE, false).first { !it.isReading }.hasFailed)
            app.routes()
            app.answer(EPISODES, ONE_EPISODE)
            val other = MovieEntry("3002", "Autre Série", "32", "")
            assertEquals(SeriesEpisodes.Known(null, isReading = false, hasFailed = true), titles().episodes(other, false).first { !it.isReading })
            assertEquals(emptyList<String>(), asked())
            assertEquals(listOf("4001"), titles().episodes(other, true).first { !it.isReading }.episodes?.map { it.key })
            assertEquals(listOf("get_series_info"), asked())
        }
    }

    /** What the screen of the series reads as [profile] sees it, whatever leads to it. */
    private suspend fun titles(profile: String = inUse()) =
        seriesTitles(graph, graph.sourceFlow.state.value as SourceState.Watching, ProfileStore(graph.database.await(), graph.clock).all().single { it.id == profile }, "Autres")

    /** The names of the series that the search of the app finds for [profile], null when it has none to look through. */
    private suspend fun found(text: String, profile: String = inUse()): List<String>? {
        val viewer = ProfileStore(graph.database.await(), graph.clock).all().single { it.id == profile }
        return seriesSearch(graph, graph.sourceFlow.state.value as SourceState.Watching, viewer).find(checkNotNull(SearchQuery.of(text)), count = 50)?.movies?.map { it.movie.name }
    }

    /** Reads the catalogue and the episodes, and leaves an episode of each series begun for [profile]. */
    private suspend fun beginAll(profile: String) {
        val source = (graph.sourceFlow.state.value as SourceState.Watching).source.id
        titles().catalogue.first { !it.isReading }
        titles().episodes(FICTIVE, false).first { !it.isReading }
        graph.keepEpisodeSeen(profile, source, "3001", "4001")
        for (series in listOf("3001", "3002", "3003")) graph.keepEpisodeResume(profile, source, series, "4001", 1_500_000, 2_400_000)
    }

    /** Neither on the wall, nor among those to resume, nor by an episode it left: each way that still leads to one is named. */
    private suspend fun assertNothingFor(profile: String) {
        val titles = titles(profile)
        val episode = MovieEntry("4001", "Le premier", null, "mkv")
        app.routes()
        val leaks = buildList {
            if (titles.catalogue.first { !it.isReading }.held != MoviesHeld.Nothing) add("catalogue")
            if (titles.categories().isNotEmpty()) add("categories")
            if (listOf("Série", "Fictive").any { found(it, profile) != null }) add("search")
            if (listOf("31", "32", null).any { key -> titles.inCategory(key, false).toList().any { it.movies.isNotEmpty() } }) add("wall")
            if (titles.begun.first().isNotEmpty()) add("begun")
            if (titles.posters.addressOf(FICTIVE) != null) add("poster")
            if (titles.episodes(FICTIVE, true).first { !it.isReading } != SeriesEpisodes.Known(emptyList(), isReading = false)) add("episodes")
            if (titles.resumes(FICTIVE).first().isNotEmpty()) add("resumes")
            if (titles.last(FICTIVE) != null) add("last")
            if (titles.seen(FICTIVE).first().isNotEmpty()) add("seen")
            if (titles.imageOf(FICTIVE, "4001") != null) add("image of an episode")
            if (titles.summaryOf(FICTIVE) != null) add("summary")
            if (titles.player(FICTIVE).resumeOf(episode) != null) add("resume of an episode")
            if (runCatching { titles.player(FICTIVE).itemOf(episode, 1_500_000) }.exceptionOrNull() !is MovieUnavailable) add("play")
            if (asked().isNotEmpty()) add("request")
        }
        assertEquals(emptyList<String>(), leaks)
    }

    @Test
    fun aSeriesAnotherDeviceJustStoppedIsKnownByItsNameAndIsToBeAskedAbout() {
        open()
        runBlocking {
            beginAll(inUse())
            val source = (graph.sourceFlow.state.value as SourceState.Watching).source.id
            suspend fun names() = titles().run { listOf(resumes(FICTIVE).first()["4001"], player(FICTIVE).elsewhere(MovieEntry("another", "Le second", null, "mkv"))).map { it?.stoppedOn } }
            assertEquals(listOf(null, null), names())
            val record = SharedRecord.Resume(inUse(), ResumeTarget.Episode(source, FICTIVE.key, "4001"))
            toldByAnotherDevice(graph, record, graph.episodeResume(inUse(), source, FICTIVE.key, "4001")!!.updatedAt, "Salon")
            assertEquals(listOf("Salon", "Salon"), names())
        }
    }

    /** Seen to its end here, an episode is not to be gone on with where another device had left it; the one after it is. */
    @Test
    fun anEpisodeEndedHereIsNotMissedAnyMore() {
        open()
        runBlocking {
            val source = (graph.sourceFlow.state.value as SourceState.Watching).source.id
            fun told(key: String, at: Long) = graph.heard.told(SharedRecord.Resume(inUse(), ResumeTarget.Episode(source, FICTIVE.key, key)), ResumePoint(600_000, 2_400_000, "Salon", at))
            suspend fun end(key: String) = titles().player(FICTIVE).seen(MovieEntry(key, "Le premier", null, "mkv"))
            graph.heard.opened(SharedRecord.Resume(inUse(), ResumeTarget.Episode(source, FICTIVE.key, "4001")), emptyMap())
            told("4001", at = 5)
            assertEquals("4001", titles().missed(FICTIVE).first()?.key)
            end("4001")
            assertEquals(null, titles().missed(FICTIVE).first())
            told("4002", at = 6)
            end("4001")
            assertEquals("4002", titles().missed(FICTIVE).first()?.key)
            titles().player(FICTIVE).opened(MovieEntry("4001", "Le premier", null, "mkv"), MovieResume(600_000, 2_400_000, 7, "Salon"))
            assertEquals("4001", titles().missed(FICTIVE).first()?.key)
        }
    }

    @Test
    fun aChildProfileIsGivenNothingOfTheSeriesItBegan() {
        open()
        val child = child()
        runBlocking {
            beginAll(child)
            assertNothingFor(child)
        }
    }

    @Test
    fun aProfileWithAnAgeCapIsGivenNothingOfTheSeriesItBegan() {
        open()
        runBlocking {
            val profile = inUse()
            beginAll(profile)
            assertEquals(2, titles().begun.first().size)
            assertNotNull(titles().imageOf(FICTIVE, "4001"))
            assertEquals("Venu avec les épisodes.", titles().summaryOf(FICTIVE))
            assertEquals(setOf("4001"), titles().seen(FICTIVE).first())
            val pass = graph.createPin(profile, checkNotNull(Pin.of("4826"))).await()
            assertTrue(graph.capRating(profile, 12, pass).await())
            assertNothingFor(profile)
        }
    }

    /** Begun while they showed, they are not to be resumed once they are locked. */
    @Test
    fun adultSeriesAreNotAmongThoseToResume() {
        open()
        app.answer("/panel/player_api.php#get_series_categories", """[{"category_id":"31","category_name":"Policiers"},{"category_id":"32","category_name":"XXX"}]""")
        app.answer(
            "/panel/player_api.php#get_series",
            """[{"series_id":3001,"name":"Fictive Series","category_id":"31"},{"series_id":3002,"name":"XXX Nuit","category_id":"31"},{"series_id":3003,"name":"Autre Série","category_id":"32"}]""",
        )
        runBlocking {
            beginAll(inUse())
            assertEquals(listOf("3001"), titles().begun.first().map { it.movie.key })
            assertEquals(listOf(listOf("Fictive Series"), emptyList(), emptyList()), listOf("Fictive", "Nuit", "Autre").map { found(it) })
        }
    }

    /** Its mark is kept, for the profile that saw it alone, and it resumes no more. */
    @Test
    fun anEpisodeSeenToItsEndIsKeptAsSeen() {
        open()
        val child = child()
        runBlocking {
            val profile = inUse()
            beginAll(profile)
            titles().player(FICTIVE).seen(MovieEntry("4001", "Le premier", null, "mkv"))
            val source = (graph.sourceFlow.state.value as SourceState.Watching).source.id
            assertEquals(setOf("4001"), graph.episodesSeen(profile, source, "3001").first())
            assertEquals(emptySet<String>(), graph.episodesSeen(child, source, "3001").first())
            assertEquals(emptyMap<String, Any>(), titles().resumes(FICTIVE).first())
            assertEquals("4001", titles().last(FICTIVE))
        }
    }

    /** What was watched is kept for the profile: its series comes first, and opens on that episode. */
    @Test
    fun aSeriesBegunIsAmongThoseToResumeAndOpensOnItsEpisode() {
        open()
        app.answer(
            EPISODES,
            """{"episodes":{"1":[{"id":"4001","episode_num":1,"title":"Le premier","container_extension":"mkv","season":1},{"id":"4002","episode_num":2,"title":"Le second","container_extension":"mkv","season":1}]}}""",
        )
        toTheSeries()
        await("Fictive Series")
        assertTrue(compose.onAllNodes(hasText("À reprendre")).fetchSemanticsNodes().isEmpty())
        runBlocking { graph.keepEpisodeResume(inUse(), graph.channelLists().filterNotNull().first().channels.keys.first().sourceId, "3001", "4002", 1_500_000, 2_400_000) }
        // As it is called here, for those that have no catalogue.
        assertTrue(runBlocking { graph.database.await().overlayFieldQueries.selectAll().executeAsList() }.any { it.record_id.startsWith("series_meta/") && it.field_ == "delivered_name" })
        await("À reprendre")
        press(Remote.UP, Remote.UP, Remote.UP)
        awaitFocus("À reprendre")
        await("Fictive Series")
        press(Remote.RIGHT)
        awaitFocus("Fictive Series")
        press(Remote.OK)
        awaitFocus("Reprendre S1 E2 à 25:00")
        press(Remote.DOWN, Remote.OK)
        awaitFocus("Le second")
        await("25:00 / 40:00")
    }

    /** The other device ended it: its button goes, and the remote, which was on it, stays on the card rather than on the menu. */
    @Test
    fun theRemoteStaysOnTheCardAsTheButtonOfAnotherDeviceGoes() {
        open()
        toTheSeries()
        await("Fictive Series")
        val source = (graph.sourceFlow.state.value as SourceState.Watching).source.id
        runBlocking { graph.keepEpisodeResume(inUse(), source, "3001", "4001", 600_000, 2_400_000) }
        await("À reprendre")
        press(Remote.UP, Remote.UP, Remote.UP)
        awaitFocus("À reprendre")
        press(Remote.RIGHT)
        awaitFocus("Fictive Series")
        press(Remote.OK)
        awaitFocus("Reprendre S1 E1 à 10:00")
        val record = SharedRecord.Resume(runBlocking { inUse() }, ResumeTarget.Episode(source, "3001", "4001"))
        graph.heard.opened(record, emptyMap())
        graph.heard.told(record, ResumePoint(1_500_000, 2_400_000, "Salon", 5))
        await("Reprendre S1 E1 à 25:00 (Salon)")
        press(Remote.DOWN)
        awaitFocus("Reprendre S1 E1 à 25:00 (Salon)")
        graph.heard.told(record, null)
        awaitFocus("Reprendre S1 E1 à 10:00")
    }

    /** As the groups of channels are: for one profile alone, the movies keeping theirs, and what was begun staying where it is gone on with. */
    @Test
    fun theCategoriesAreHiddenAndMovedForTheProfileInUseAlone() {
        open()
        runBlocking {
            val profile = inUse()
            beginAll(profile)
            app.routes()
            val other = child("Tom")
            fun names(all: List<MovieCategory>) = all.map { it.name }
            val organizer = checkNotNull(titles().organizer)
            assertEquals(GestureEnd.Done, organizer.move("32", after = null, before = "31"))
            assertEquals(listOf("Drames", "Policiers"), names(titles().categories()))
            assertEquals(GestureEnd.Failed, organizer.move("32", after = "gone", before = null))
            assertEquals(GestureEnd.Done, organizer.hide(mapOf("31" to "Policiers")))
            assertEquals(listOf("Drames"), names(titles().categories()))
            assertTrue(organizer.hidesSome())
            assertEquals(setOf("3001", "3002"), titles().begun.first().map { it.movie.key }.toSet())
            assertEquals(listOf("Autre Série"), found("serie"))
            assertEquals("a child has none to arrange", null, titles(other).organizer)
            val movies = graph.categoryArrangement(profile, TitleKind.MOVIES, (graph.sourceFlow.state.value as SourceState.Watching).source.id)
            assertEquals(CategoryArrangement(), movies)
            assertEquals(GestureEnd.Done, organizer.show(setOf("31")))
            assertEquals(listOf("Drames", "Policiers"), names(titles().categories()))
            assertFalse(organizer.hidesSome())
            assertEquals("all of them at once", GestureEnd.Done, organizer.hide(mapOf("31" to "Policiers", "32" to "Drames")))
            assertEquals(emptyList<String>(), names(titles().categories()))
            assertEquals(CategoryArrangement(), graph.categoryArrangement(profile, TitleKind.MOVIES, (graph.sourceFlow.state.value as SourceState.Watching).source.id))
            assertEquals(GestureEnd.Done, organizer.show(setOf("31", "32")))
            assertEquals(listOf("Drames", "Policiers"), names(titles().categories()))
            assertEquals(emptyList<String>(), asked())
        }
    }

    /** Whole series, none of which is a movie of the same key. */
    @Test
    fun aSeriesIsAFavouriteAndInAPlaylistOfItsOwn() {
        open()
        readTheSeries()
        runBlocking {
            app.routes()
            val lists = checkNotNull(titles().lists)
            suspend fun told() = lists.all.first().map { list -> list.titles.map { it.key } }
            assertEquals(GestureEnd.Done, lists.setFavourite(FICTIVE, isFavourite = true))
            val made = lists.make("Hiver", FICTIVE)
            assertEquals(GestureEnd.Done, made.end)
            assertEquals(listOf(listOf("3001"), listOf("3001")), told())
            assertEquals(GestureEnd.Done, lists.remove(made.line, FICTIVE))
            assertEquals(listOf(listOf("3001"), emptyList()), told())
            assertNull("a child has none", titles(child("Tom")).lists)
            assertEquals(emptyList<String>(), asked())
        }
    }

    /** Kept while they showed, they leave the lists once they are locked, and with a category that is hidden. */
    @Test
    fun adultOrHiddenSeriesAreInNoListOfTheProfile() {
        open()
        runBlocking {
            val id = graph.sources.await().all().single().id
            val all = listOf("3001" to "Fictive Series", "3002" to "XXX Nuit").map { (key, name) -> MovieEntry(key, name, "31", "") } + MovieEntry("3003", "Autre Série", "32", "")
            graph.series.await().write(id, listOf(ReadCategory("31", "Policiers", 0), ReadCategory("32", "XXX", 1)), all.map { ReadSeries(it.key, it.name, it.categoryKey, null) }.asFlow())
            val lists = checkNotNull(titles().lists)
            val playlist = lists.make("Hiver", null).line
            all.forEach {
                assertEquals(GestureEnd.Done, lists.setFavourite(it, isFavourite = true))
                assertEquals(GestureEnd.Done, lists.add(playlist, it))
            }
            suspend fun told() = checkNotNull(titles().lists).all.first().map { list -> list.titles.map { it.key } }
            assertEquals(List(2) { listOf("3001") }, told())
            val organizer = checkNotNull(titles().organizer)
            assertEquals(GestureEnd.Done, organizer.hide(mapOf("31" to "Policiers")))
            assertEquals(List(2) { emptyList<String>() }, told())
            assertEquals(GestureEnd.Done, organizer.show(setOf("31")))
            graph.showAdults(checkNotNull(graph.createPin(inUse(), checkNotNull(Pin.of("4826"))).await()))
            assertEquals(List(2) { listOf("3001", "3002", "3003") }, told())
        }
    }

    @Test
    fun aSeriesTakenOutOfThoseToResumeKeepsWhatWasSeen() {
        open()
        runBlocking {
            val profile = inUse()
            beginAll(profile)
            val source = (graph.sourceFlow.state.value as SourceState.Watching).source.id
            graph.keepEpisodeSeen(profile, source, "3001", "4001")
            graph.keepEpisodeResume(profile, source, "3001", "4001", 1_500_000, 2_400_000)
            app.routes()
            val before = titles().begun.first()
            val putBack = checkNotNull(titles().leaveBegun(FICTIVE))
            assertEquals(listOf("3002"), titles().begun.first().map { it.movie.key })
            assertEquals(setOf("4001"), graph.episodesSeen(profile, source, "3001").first())
            assertEquals(setOf("4001"), titles().resumes(FICTIVE).first().keys)
            assertTrue(putBack())
            assertEquals(before, titles().begun.first())
            assertEquals(emptyList<String>(), asked())
        }
    }

    @Test
    fun adultSeriesAreNotShown() {
        open()
        app.answer("/panel/player_api.php#get_series_categories", """[{"category_id":"31","category_name":"Policiers"},{"category_id":"32","category_name":"XXX"}]""")
        app.answer(
            "/panel/player_api.php#get_series",
            """[{"series_id":3001,"name":"Fictive Series","category_id":"31"},{"series_id":3002,"name":"XXX Nuit","category_id":"31"},{"series_id":3003,"name":"Autre Série","category_id":"32"}]""",
        )
        toTheSeries()
        await("Fictive Series")
        await("1 série")
        assertTrue(compose.onAllNodes(hasText("XXX", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    private fun toTheSearch(downs: Int = 3) {
        toTheRail()
        repeat(downs) { press(Remote.DOWN) }
        awaitOnTheRail("Rechercher")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SEARCH_TEXT_TAG) }
    }

    private fun search(text: String) {
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement(text)
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performImeAction()
    }

    private fun readTheSeries() = runBlocking {
        val id = graph.sources.await().all().single().id
        graph.series.await().write(id, listOf(ReadCategory("31", "Policiers", 0), ReadCategory("32", "XXX", 1)), listOf(ReadSeries("3001", "Gamma Série", "31", null), ReadSeries("3002", "Gamma Nuit", "32", null)).asFlow())
    }

    /** The search looks through what is there; the page of a series alone asks, for its episodes. Back leads to the search as it was. */
    @Test
    fun aSeriesFoundOpensItsPageAndLeadsBackToTheSearch() {
        var ahead = Duration.ZERO
        app.clock = object : Clock { override fun now() = Clock.System.now() + ahead }
        app.answer(SHORT_GUIDE, """{"epg_listings":[]}""")
        open()
        readTheSeries()
        // The list asks what is on once the remote stays on a channel: that one is not for the search.
        compose.waitUntil(TIMEOUT_MS) { SHORT_GUIDE in app.routes() }
        app.awaitIdle()
        toTheSearch()
        // Long enough for that answer to hide no other request.
        ahead = 31.minutes
        search("gamma")
        awaitCursor("Gamma Série")
        assertTrue("an adult one is not found", compose.onAllNodes(hasText("Gamma Nuit")).fetchSemanticsNodes().isEmpty())
        assertEquals(emptyList<String>(), app.routes().filter { "player_api" in it })
        press(Remote.OK)
        awaitFocus("Lire S1 E1")
        assertFalse(has(SEARCH_TEXT_TAG))
        assertEquals(listOf(EPISODES), app.routes().filter { "player_api" in it })
        back()
        awaitCursor("Gamma Série")
        // The arrow to the start, from the episodes of the only season, then from the card, out.
        press(Remote.OK)
        awaitFocus("Lire S1 E1")
        press(Remote.DOWN, Remote.OK)
        awaitFocus("Le premier")
        press(Remote.LEFT)
        awaitFocus("Épisodes")
        press(Remote.LEFT)
        awaitCursor("Gamma Série")
        assertEquals(emptyList<String>(), app.routes().filter { "player_api" in it })
    }

    /** Neither list was ever read: each has its own offer, and only the one the viewer takes is asked for. */
    @Test
    fun aSearchBeforeTheSeriesWereEverReadOffersToOpenThem() {
        open()
        app.routes()
        toTheSearch()
        search("zorgol")
        awaitCursor("Ouvrir Films")
        press(Remote.UP, Remote.RIGHT, Remote.DOWN)
        awaitCursor("Ouvrir Séries")
        assertEquals(emptyList<String>(), asked())
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SERIES_TAG) }
        await("Fictive Series")
        assertEquals(listOf("get_series_categories", "get_series"), asked())
        back()
        awaitOnTheRail("Séries")
    }

    private fun assertNoSeriesInTheSearch() {
        toTheSearch(downs = 1)
        search("gamma")
        awaitCursor("Gamma")
        compose.waitForIdle()
        listOf("Séries", "séries", "Gamma Série").forEach { assertTrue(it, compose.onAllNodes(hasText(it, substring = true)).fetchSemanticsNodes().isEmpty()) }
    }

    @Test
    fun aChildProfileFindsNoSeries() {
        open()
        readTheSeries()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Gamma")
        assertNoSeriesInTheSearch()
    }

    @Test
    fun aProfileWithAnAgeCapFindsNoSeries() {
        open()
        readTheSeries()
        runBlocking {
            val pass = graph.createPin(inUse(), checkNotNull(Pin.of("4826"))).await()
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        awaitCursor("Gamma")
        assertNoSeriesInTheSearch()
    }

    private fun assertNoSeries() {
        awaitCursor("Gamma")
        toTheRail()
        awaitOnTheRail("TV")
        assertTrue(compose.onAllNodes(hasText("Séries")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aChildProfileHasNoSeries() {
        open()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        assertNoSeries()
    }

    /** Capped while its series are open under the rail, a profile is shown none from then on. */
    @Test
    fun aProfileWithAnAgeCapHasNoSeries() {
        open()
        toTheSeries()
        await("Drames")
        back()
        awaitOnTheRail("Séries")
        runBlocking {
            val pass = graph.createPin(inUse(), checkNotNull(Pin.of("4826"))).await()
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        compose.waitUntil(TIMEOUT_MS) { !has(SERIES_TAG) }
        assertNoSeries()
    }

    @Test
    fun theSeriesCloseOnceTheProfileIsMadeAChildsElsewhere() {
        open()
        toTheSeries()
        await("Fictive Series")
        makeItAChildElsewhere()
        compose.waitUntil(TIMEOUT_MS) { !has(SERIES_TAG) }
        awaitCursor("Gamma")
        toTheRail()
        awaitOnTheRail("TV")
        listOf("Films", "Séries").forEach { assertTrue(it, compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isEmpty()) }
    }

    private companion object {
        const val WAIT = "Les épisodes n’ont pas pu être chargés. Réessayez dans quelques minutes."
        val FICTIVE = MovieEntry("3001", "FR - Fictive Series", "31", "")
        const val EPISODES = "/panel/player_api.php#get_series_info"
        const val SHORT_GUIDE = "/panel/player_api.php#get_short_epg"
        const val ONE_EPISODE = """{"episodes":{"1":[{"id":"4001","episode_num":1,"title":"Le premier","container_extension":"mkv","season":1,"info":{"movie_image":"http://image.invalid/4001.jpg"}}]}}"""
    }
}
