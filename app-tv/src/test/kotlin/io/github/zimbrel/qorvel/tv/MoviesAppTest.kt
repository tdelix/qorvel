package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.movies.FOUND_MOVIE_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_PLAY_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_TAG
import io.github.zimbrel.qorvel.tv.movies.movieSearch
import io.github.zimbrel.qorvel.tv.movies.moviesSource
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.series.seriesSearch
import io.github.zimbrel.qorvel.tv.series.seriesTitles
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The movies reached from the rail, over the whole app, with a fictive Xtream panel. */
@OptIn(ExperimentalTestApi::class)
class MoviesAppTest : ProfilesAppTest() {

    private fun open() {
        graph = app.start()
        app.serveXtream()
        app.answer("/panel/player_api.php#get_vod_categories", """[{"category_id":"21","category_name":"Action"},{"category_id":"22","category_name":"Drame"}]""")
        app.answer(
            "/panel/player_api.php#get_vod_streams",
            """[{"stream_id":2001,"name":"Fictive Film","category_id":"21","container_extension":"mkv"},{"stream_id":2002,"name":"Autre Film","category_id":"22","container_extension":"mp4"}]""",
        )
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

    private fun toTheMovies() {
        toTheRail()
        press(Remote.DOWN)
        awaitOnTheRail("Films")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(MOVIES_TAG) }
    }

    @Test
    fun theMoviesOfTheSourceAreReadOnceAndBackLeadsToTheRail() {
        open()
        app.routes()
        toTheMovies()
        await("Drame")
        // Its movies are there without a key.
        await("Fictive Film")
        assertEquals(listOf("get_vod_categories", "get_vod_streams"), app.routes().filter { "get_vod" in it }.map { it.substringAfter('#') })
        press(Remote.DOWN)
        await("Autre Film")
        press(Remote.UP)
        await("Fictive Film")
        press(Remote.RIGHT)
        awaitFocus("Fictive Film")
        // Back: up to the categories, then to the rail, which gives them back.
        back()
        compose.waitForIdle()
        awaitFocus("Action")
        back()
        awaitOnTheRail("Films")
        press(Remote.RIGHT)
        awaitFocus("Action")
        back()
        awaitOnTheRail("Films")
        // Again: the catalogue of the day is there, nothing is asked of the panel.
        app.routes()
        fromTheRailToTheList()
        awaitCursor("Gamma")
        toTheMovies()
        await("Drame")
        assertEquals(emptyList<String>(), app.routes().filter { "get_vod" in it })
    }

    /** Nothing plays: there is only the app to leave. */
    @Test
    fun aLongBackFromTheMoviesWithoutAChannelAsksWhetherToLeave() {
        open()
        toTheMovies()
        await("Drame")
        holdBack()
        compose.waitUntil(TIMEOUT_MS) { has(QUIT_DIALOG_TAG) }
        awaitFocus("Quitter")
        press(Remote.LEFT, Remote.OK)
        awaitNoDialog()
        awaitFocus("Action")
    }

    /** From where it stopped to its start again, the provider being asked for nothing. */
    @Test
    fun aMovieTakenOutOfThoseToResumeStartsAgainUnlessItIsPutBack() {
        open()
        val source = runBlocking { graph.channelLists().filterNotNull().first() }.channels.keys.first().sourceId
        runBlocking { graph.keepMovieResume(inUse(), source, "2001", 1_500_000, 2_400_000) }
        fun resume() = runBlocking { graph.movieResume(inUse(), source, "2001") }?.positionMs
        toTheMovies()
        // Its line comes above the category the remote is on, with the catalogue just read.
        await("À reprendre")
        awaitFocus("Action")
        runBlocking {
            graph.keepMovieResume(inUse(), source, "2001", 1_500_000, 2_400_000)
            // As it is called here, for those that have no catalogue.
            assertNotNull(graph.database.await().overlayFieldQueries.selectField("movie_meta/$source/2001", "delivered_name").executeAsOneOrNull()?.value_text)
        }
        press(Remote.UP, Remote.UP, Remote.UP)
        awaitFocus("À reprendre")
        press(Remote.RIGHT)
        awaitFocus("Fictive Film")
        app.routes()
        val putBack = runBlocking { checkNotNull(graph.leaveBegunMovie(inUse(), source, "2001")) }
        assertEquals(null, resume())
        assertTrue(runBlocking { putBack() })
        assertEquals(1_500_000L, resume())
        assertEquals(emptyList<String>(), app.routes().filter { "vod" in it })
    }

    @Test
    fun aMovieAnotherDeviceJustStoppedIsKnownByItsNameAndIsToBeAskedAbout() {
        open()
        val source = runBlocking { graph.channelLists().filterNotNull().first() }.channels.keys.first().sourceId
        runBlocking {
            val movie = MovieEntry("2001", "Fictive Film", "21", "mkv")
            val movies = moviesOf(inUse())
            graph.keepMovieResume(inUse(), source, "2001", 1_500_000, 2_400_000)
            assertEquals(listOf(null, null), listOf(movies.resumes(movie).first()!!.stoppedOn, movies.player.elsewhere(movie)))
            toldByAnotherDevice(graph, SharedRecord.Resume(inUse(), ResumeTarget.Movie(source, "2001")), graph.movieResume(inUse(), source, "2001")!!.updatedAt, "Salon")
            assertEquals(listOf("Salon", "Salon"), listOf(movies.resumes(movie).first(), movies.player.elsewhere(movie)).map { it?.stoppedOn })
        }
    }

    /** Seen to its end here, a movie is not to be gone on with where another device had left it. */
    @Test
    fun aMovieEndedHereIsNotMissedAnyMore() {
        open()
        val source = runBlocking { graph.channelLists().filterNotNull().first() }.channels.keys.first().sourceId
        runBlocking {
            val movie = MovieEntry("2001", "Fictive Film", "21", "mkv")
            val (movies, record) = moviesOf(inUse()) to SharedRecord.Resume(inUse(), ResumeTarget.Movie(source, "2001"))
            graph.heard.opened(record, emptyMap())
            val stop = ResumePoint(1_500_000, 2_400_000, "Salon", 5)
            graph.heard.told(record, stop)
            assertEquals("Salon", movies.missed(movie).first()?.stoppedOn)
            movies.player.seen(movie)
            assertEquals(null, movies.missed(movie).first())
            graph.heard.told(record, stop)
            assertEquals("told again", null, movies.missed(movie).first())
            movies.player.opened(movie, MovieResume(1_500_000, 2_400_000, 6, "Salon"))
            assertEquals("Salon", movies.missed(movie).first()?.stoppedOn)
        }
    }

    /** From the poster to the lines above the categories: the catalogue is not asked for again. */
    @Test
    fun aFavouriteAndAPlaylistAreKeptAndLeaveWithTheirCategory() {
        open()
        toTheMovies()
        await("Fictive Film")
        app.routes()
        press(Remote.RIGHT)
        awaitFocus("Fictive Film")
        choose("Ajouter aux favoris")
        await("Ajouté aux favoris : Fictive Film")
        choose("Ajouter à une playlist…")
        await("Nouvelle playlist")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasSetTextAction() and hasAnyAncestor(isDialog()), TIMEOUT_MS)
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Soirée")
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performImeAction()
        await("Playlist créée : Soirée")
        awaitNoDialog()
        awaitFocus("Fictive Film")
        press(Remote.LEFT)
        awaitFocus("Action")
        press(Remote.UP, Remote.UP)
        awaitFocus("Soirée")
        await("Fictive Film")
        press(Remote.UP)
        awaitFocus("Favoris")
        await("Fictive Film")

        fun lists(profile: String) = runBlocking { moviesOf(profile).lists?.all?.first()?.map { list -> list.titles.map { it.name } } }
        assertEquals(listOf(listOf("Fictive Film"), listOf("Fictive Film")), lists(inUse()))
        val watching = graph.sourceFlow.state.value as SourceState.Watching
        fun found(profile: ViewerProfile) = movieSearch(graph, watching, profile).lists to seriesSearch(graph, watching, profile).lists
        val own = runBlocking { graph.profile.filterNotNull().first() }
        assertEquals("the same from the search", lists(inUse()), runBlocking { found(own).first?.all?.first()?.map { list -> list.titles.map { it.name } } })
        assertEquals(null to null, found(own.copy(isChild = true)))
        assertEquals(null to null, found(own.copy(ratingCap = 12)))
        val other = child("Tom")
        assertNull("a child is shown no movie", lists(other))
        val capped = runBlocking { graph.profile.filterNotNull().first() }.copy(ratingCap = 12)
        assertNull("nor is a profile with an age cap", moviesSource(graph, watching, capped, "None").lists)
        assertNull(runBlocking { seriesTitles(graph, watching, capped, "None") }.lists)
        runBlocking {
            val series = seriesTitles(graph, watching, graph.profile.filterNotNull().first(), "None")
            assertEquals("the series have their own", listOf(emptyList<String>()), series.lists?.all?.first()?.map { list -> list.titles.map { it.name } })
            val organizer = checkNotNull(moviesOf(inUse()).organizer)
            assertEquals(GestureEnd.Done, organizer.hide(mapOf("21" to "Action")))
            assertEquals(listOf(emptyList<String>(), emptyList()), lists(inUse()))
            assertEquals(GestureEnd.Done, organizer.show(setOf("21")))
            assertEquals(listOf(listOf("Fictive Film"), listOf("Fictive Film")), lists(inUse()))
        }
        assertEquals(emptyList<String>(), app.routes().filter { "vod" in it && it != DETAILS })
    }

    private suspend fun moviesOf(profile: String) =
        moviesSource(graph, graph.sourceFlow.state.value as SourceState.Watching, graph.profiles().first().first { it.id == profile }, "None")

    /** Hidden by a long OK, found no more, and shown again by the hidden items: the provider is asked for nothing. */
    @Test
    fun aCategoryHiddenLeavesTheMoviesAndTheSearchUntilItIsShownAgain() {
        open()
        toTheMovies()
        await("Fictive Film")
        app.routes()
        choose("Masquer la catégorie « Action »")
        await("Catégorie masquée : Action")
        awaitFocus("Drame")
        assertTrue(compose.onAllNodes(hasText("Action")).fetchSemanticsNodes().isEmpty())
        press(Remote.DOWN)
        back()
        awaitOnTheRail("Films")
        press(Remote.DOWN, Remote.DOWN)
        awaitOnTheRail("Rechercher")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SEARCH_TEXT_TAG) }
        type("film")
        awaitCursor("Autre Film")
        assertTrue(compose.onAllNodes(hasText("Films (1)")).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(hasText("Fictive Film")).fetchSemanticsNodes().isEmpty())

        val hidden = runBlocking { graph.organizer.hidden.first { it.isNotEmpty() } }
        assertEquals(listOf("Action"), hidden.map { it.name })
        assertEquals(GestureEnd.Done, runBlocking { graph.organizer.write(OrganizeGesture.Show(hidden.single().item)).await() })
        type("fictive")
        awaitCursor("Fictive Film")
        assertEquals(emptyList<String>(), moviesAsked())
    }

    private fun assertNoMovies() {
        awaitCursor("Gamma")
        toTheRail()
        awaitOnTheRail("TV")
        listOf("Films", "Séries").forEach { assertTrue(it, compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isEmpty()) }
        press(Remote.DOWN)
        awaitOnTheRail("Rechercher")
    }

    @Test
    fun aChildProfileHasNoMovies() {
        open()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        assertNoMovies()
    }

    /** Capped while its movies are open under the rail, a profile is shown none from then on. */
    @Test
    fun aProfileWithAnAgeCapHasNoMovies() {
        open()
        toTheMovies()
        await("Drame")
        back()
        awaitOnTheRail("Films")
        runBlocking {
            val pass = graph.createPin(inUse(), checkNotNull(Pin.of("4826"))).await()
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        compose.waitUntil(TIMEOUT_MS) { !has(MOVIES_TAG) }
        assertNoMovies()
    }

    // --- from the search

    private fun toTheSearch(downs: Int = 3) {
        toTheRail()
        repeat(downs) { press(Remote.DOWN) }
        awaitOnTheRail("Rechercher")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SEARCH_TEXT_TAG) }
    }

    private fun type(text: String, isEnded: Boolean = true) {
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement(text)
        if (isEnded) compose.onNodeWithTag(SEARCH_TEXT_TAG).performImeAction()
    }

    private fun moviesAsked() = app.routes().filter { "get_vod" in it }

    /** On a movie of the results a screen reader says its tab, its title and its category, the poster being left out. */
    @Test
    fun aMovieFoundIsReadAloudAsItsTitleAndItsCategory() {
        open()
        toTheMovies()
        await("Fictive Film")
        back()
        awaitOnTheRail("Films")
        press(Remote.DOWN, Remote.DOWN)
        awaitOnTheRail("Rechercher")
        app.routes()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SEARCH_TEXT_TAG) }
        type("film")
        awaitCursor("Autre Film")
        press(Remote.DOWN)
        awaitCursor("Fictive Film")
        val said = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
            .fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }
        assertTrue("said: $said", said.any { it.endsWith("Fictive Film, Action") })
    }

    /** The search looks through what is there: from the text to the page of a movie and back, the panel is asked for what is told of that movie alone, once. */
    @Test
    fun aMovieIsFoundByTheSearchWhichBackGivesBackAsItWas() {
        open()
        app.answer(DETAILS, """{"info":{"plot":"A fictive summary."}}""")
        toTheMovies()
        // The whole catalogue is there: its movies are asked for after its categories.
        await("Fictive Film")
        back()
        awaitOnTheRail("Films")
        press(Remote.DOWN, Remote.DOWN)
        awaitOnTheRail("Rechercher")
        app.routes()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SEARCH_TEXT_TAG) }
        type("film")
        awaitCursor("Autre Film")
        assertTrue(compose.onAllNodes(hasText("Films (2)")).fetchSemanticsNodes().isNotEmpty())
        press(Remote.DOWN)
        awaitCursor("Fictive Film")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        assertTrue(has(FOUND_MOVIE_TAG))
        assertFalse(has(SEARCH_TEXT_TAG))
        await("Action")
        await("A fictive summary.")
        back()
        awaitCursor("Fictive Film")
        assertFalse(has(FOUND_MOVIE_TAG))
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        press(Remote.LEFT)
        awaitCursor("Fictive Film")
        assertEquals("what is told of it, once", listOf(DETAILS), app.routes().filter { "player_api" in it })
    }

    /** Asked for the page that is open alone, and once: until the source is refreshed. */
    @Test
    fun whatIsToldOfAMovieIsAskedOnceForItsPage() {
        open()
        app.answer(DETAILS, """{"info":{"plot":"A fictive summary.","duration_secs":6720,"releasedate":"2019-05-01"}}""")
        val asked = mutableListOf<String>()
        fun details() = app.routes().let { routes -> asked += routes.filter { it == DETAILS }; asked.size }
        fun openAndClose() {
            press(Remote.OK)
            await("A fictive summary.")
            await("2019 · 1 h 52 min")
            back()
            awaitFocus("Fictive Film")
        }
        toTheMovies()
        await("Fictive Film")
        press(Remote.RIGHT)
        awaitFocus("Fictive Film")
        assertEquals("asked for by the wall", 0, details())
        val played = runBlocking {
            val profile = graph.profile.filterNotNull().first()
            moviesSource(graph, graph.sourceFlow.state.value as SourceState.Watching, profile, "None").player
        }
        val movie = MovieEntry("2001", "Fictive Film", "21", "mkv")
        assertNull("known before its page was open", runBlocking { played.announcedOf(movie) })
        openAndClose()
        openAndClose()
        assertEquals(6_720_000L, runBlocking { played.announcedOf(movie) })
        assertEquals("asked for to play it", 1, details())
        runBlocking {
            val id = graph.sources.await().all().single().id
            graph.sourceManager.refreshSource(id, null).await()
            graph.sourceManager.refreshing.first { it.isEmpty() }
        }
        openAndClose()
        assertEquals(2, details())
    }

    /** Asked of the panel once the remote stays on the poster, and kept: its page asks nothing more. */
    @Test
    fun whatIsToldAboveTheWallIsKeptForThePage() {
        open()
        app.answer(DETAILS, """{"info":{"plot":"A fictive summary."}}""")
        toTheMovies()
        await("Fictive Film")
        press(Remote.RIGHT)
        awaitFocus("Fictive Film")
        await("A fictive summary.")
        assertEquals(1, app.routes().count { it == DETAILS })
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(MOVIES_PLAY_TAG) }
        await("A fictive summary.")
        back()
        awaitFocus("Fictive Film")
        await("A fictive summary.")
        assertEquals(0, app.routes().count { it == DETAILS })
    }

    /** The panel refuses it above the wall: nothing is said of it, and the page of the movie asks all the same. */
    @Test
    fun aRefusalAboveTheWallIsNotThatOfThePage() {
        open()
        app.answer(DETAILS) { MockResponse.Builder().code(403).build() }
        toTheMovies()
        await("Fictive Film")
        press(Remote.RIGHT)
        awaitFocus("Fictive Film")
        val asked = mutableListOf<String>()
        fun details() = app.routes().let { routes -> asked += routes.filter { it == DETAILS }; asked.size }
        compose.waitUntil(TIMEOUT_MS) { details() == 1 }
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        assertEquals(1, details())
        app.answer(DETAILS, """{"info":{"plot":"A fictive summary."}}""")
        press(Remote.OK)
        await("A fictive summary.")
        assertEquals(2, details())
    }

    /** Whatever it is asked for by, a profile that is shown no movie is told nothing of one, not even what is kept. */
    @Test
    fun aProfileWithAnAgeCapIsToldNothingOfAMovie() {
        open()
        app.answer(DETAILS, """{"info":{"plot":"A fictive summary."}}""")
        val movie = MovieEntry("2001", "Fictive Film", "21", "mkv")
        runBlocking {
            val watching = graph.sourceFlow.state.value as SourceState.Watching
            val profile = graph.profile.filterNotNull().first()
            suspend fun told(capped: Boolean) = moviesSource(graph, watching, if (capped) profile.copy(ratingCap = 12) else profile, "None").let { listOf(it.askedOf(movie), it.toldOf(movie)).map { told -> told?.summary } }
            readTheMovies()
            assertEquals(List(2) { "A fictive summary." }, told(capped = false))
            assertEquals(List(2) { null }, told(capped = true))
        }
    }

    @Test
    fun aSearchBeforeTheMoviesWereEverReadOffersToOpenThem() {
        open()
        app.routes()
        toTheSearch()
        type("zorgol")
        awaitCursor("Ouvrir Films")
        assertEquals(emptyList<String>(), moviesAsked())
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(MOVIES_TAG) }
        await("Fictive Film")
        assertEquals(2, moviesAsked().size)
        back()
        awaitOnTheRail("Films")
    }

    /** Its provider was asked and has none: nothing is offered. */
    @Test
    fun aSourceKnownToHaveNoMovieHasNoTabForThem() {
        open()
        app.answer("/panel/player_api.php#get_vod_categories", "[]")
        app.answer("/panel/player_api.php#get_vod_streams", "[]")
        toTheMovies()
        await("Cette source n’a aucun film.")
        back()
        awaitOnTheRail("Films")
        press(Remote.DOWN, Remote.DOWN, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SEARCH_TEXT_TAG) }
        type("gamma")
        awaitCursor("Gamma")
        assertNoMoviesInTheSearch()
    }

    private fun assertNoMoviesInTheSearch() {
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText("Films", substring = true)).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodes(hasText("films", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    private fun readTheMovies() = runBlocking {
        val id = graph.sources.await().all().single().id
        graph.movies.await().write(id, listOf(ReadCategory("21", "Action", 0)), flowOf(ReadMovie("2001", "Gamma Film", "21", null, "mkv")))
    }

    @Test
    fun aChildProfileFindsNoMovie() {
        open()
        readTheMovies()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Gamma")
        toTheSearch(downs = 1)
        type("gamma")
        awaitCursor("Gamma")
        assertNoMoviesInTheSearch()
    }

    @Test
    fun aProfileWithAnAgeCapFindsNoMovie() {
        open()
        readTheMovies()
        runBlocking {
            val pass = graph.createPin(inUse(), checkNotNull(Pin.of("4826"))).await()
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        awaitCursor("Gamma")
        toTheSearch(downs = 1)
        type("gamma")
        awaitCursor("Gamma")
        assertNoMoviesInTheSearch()
    }

    /** An M3U list and a portal have none: nothing is offered, though nothing was ever read. */
    @Test
    fun aPortalHasNoTabForMovies() {
        graph = app.start()
        showPortal()
        toTheSearch()
        type("delta")
        awaitCursor("Delta")
        assertNoMoviesInTheSearch()
    }

    private companion object {
        const val DETAILS = "/panel/player_api.php#get_vod_info"
    }
}
