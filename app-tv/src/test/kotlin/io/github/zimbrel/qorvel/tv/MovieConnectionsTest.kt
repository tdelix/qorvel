package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_CARD_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_LIST_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_PLAY_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIE_SIGN_TAG
import io.github.zimbrel.qorvel.tv.reminders.REMINDER_TAG
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * From a channel to a movie and back, over the whole app: its panel sends each stream on through a relay that sees its connections as a
 * provider would, and never sees two at once. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class MovieConnectionsTest : ProfilesAppTest() {

    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)

    @After
    fun closeRelay() {
        connections?.close()
    }

    /** Gamma plays in the window above the list. */
    private fun openAndPlay() {
        openTheList()
        press(Remote.OK)
        awaitStream(1, LIVE)
        awaitTag(INSET_TAG)
    }

    /** @param isWatched its panel is behind the relay too, the requests for its lists seen as its streams are. */
    private fun openTheList(isWatched: Boolean = false) {
        graph = app.start()
        connections = WatchedConnections(app.server.port)
        app.serveXtream()
        app.answer("/panel/player_api.php#get_vod_categories", """[{"category_id":"21","category_name":"Action"}]""")
        app.answer("/panel/player_api.php#get_vod_streams", """[{"stream_id":2001,"name":"Fictive Film","category_id":"21","container_extension":"mkv"}]""")
        sendOn("/panel/live/$USER/$PASSWORD/7.ts", LIVE)
        sendOn("/panel/movie/$USER/$PASSWORD/2001.mkv", MOVIE)
        runBlocking {
            val resolved = SourceEntry.Xtream(if (isWatched) relay.url("/panel") else app.address("/panel"), USER, PASSWORD).resolve()
            graph.importer.await().import(graph.sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets))
        }
        show()
        awaitCursor("Gamma")
        if (isWatched) awaitThePanelQuiet()
    }

    /**
     * What the screens ask of the panel by themselves as they show (the guide of the source, the short guide of the channel under the
     * cursor) comes as it comes, and may use a second connection beside the one that carries the rest; that one then waits idle, and a
     * count of the connections would meet it. Waits for both to be asked for, then lets go of every connection that waits idle until none
     * is left: what is counted after is what the test itself provokes, and a connection that stays open is still counted.
     */
    private fun awaitThePanelQuiet() {
        val asked = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) {
            asked += app.routes().also { streams += it.filter { route -> route == LIVE || route == MOVIE } }
            "/panel/xmltv.php" in asked && "/panel/player_api.php#get_short_epg" in asked
        }
        compose.waitUntil(TIMEOUT_MS) {
            graph.okHttp.connectionPool.evictAll()
            relay.openNow() == 0
        }
    }

    private fun sendOn(route: String, to: String) {
        app.answer(route) { MockResponse.Builder().code(302).addHeader("Location", relay.url(to)).build() }
        app.answer(to) { app.heldStream() }
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT_MS) { has(tag) }

    private fun awaitOnTheRail(entry: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(entry) and hasAnyAncestor(hasTestTag(RAIL_TAG)), TIMEOUT_MS)

    private val streams = mutableListOf<String>()

    /** The [count]th stream since the start is open, alone, and is [path]. */
    private fun awaitStream(count: Int, path: String) {
        compose.waitUntil(TIMEOUT_MS) {
            streams += app.routes().filter { it == LIVE || it == MOVIE }
            relay.openedSoFar() == count && relay.openNow() == 1 && streams.size == count
        }
        assertEquals(path, streams.last())
        assertEquals("streams open at once, as the provider saw them", 1, relay.most())
    }

    private fun toTheMovies() {
        toTheRail()
        press(Remote.DOWN)
        awaitOnTheRail("Films")
        press(Remote.OK)
        awaitTag(MOVIES_TAG)
        awaitFocus("Action")
    }

    /** From the channel in its window to the movie on the whole screen. */
    private fun playTheMovie() {
        toTheMovies()
        // Gone before any movie is asked for.
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        press(Remote.OK)
        awaitTag(MOVIES_LIST_TAG)
        awaitFocus("Fictive Film")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, MOVIE)
        awaitRefreshesHeldBack()
    }

    /** A refresh is one more connection to the provider of what plays. */
    private fun awaitRefreshesHeldBack() {
        compose.waitUntil(TIMEOUT_MS) { graph.priority.isPlaying }
        compose.waitForIdle()
        assertTrue("the refreshes run beside what plays", graph.priority.isPlaying)
    }

    @Test
    fun backOutOfTheMoviesOneLevelAtATimeTheChannelPlaysAgain() {
        openAndPlay()
        playTheMovie()
        back()
        awaitTag(MOVIES_CARD_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        back()
        awaitTag(MOVIES_LIST_TAG)
        back()
        awaitFocus("Action")
        assertEquals("nothing plays over the movies", 2, relay.openedSoFar())
        back()
        awaitOnTheRail("Films")
        assertEquals("nothing plays over the movies", 2, relay.openedSoFar())
        fromTheRailToTheList()
        awaitCursor("Gamma")
        assertTrue(has(INSET_TAG))
        assertFalse(has(MOVIES_TAG))
        awaitStream(3, LIVE)
        awaitRefreshesHeldBack()
    }

    /** The screen that takes the place of the movies has the channel in its window again, opened once. */
    @Test
    fun eachEntryOfTheRailGivesTheChannelBackInItsWindow() {
        openAndPlay()
        toTheMovies()
        var opened = 1
        for ((downs, tag) in listOf(2 to SEARCH_TAG, 4 to SETTINGS_TAG)) {
            compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
            back()
            awaitOnTheRail("Films")
            repeat(downs) { press(Remote.DOWN) }
            press(Remote.OK)
            awaitTag(tag)
            awaitTag(INSET_TAG)
            awaitStream(++opened, LIVE)
            awaitRefreshesHeldBack()
            back()
            compose.waitUntilExactlyOneExists(hasTestTag(RAIL_TAG), TIMEOUT_MS)
            repeat(downs) { press(Remote.UP) }
            awaitOnTheRail("Films")
            press(Remote.OK)
            awaitTag(MOVIES_TAG)
            awaitFocus("Action")
        }
    }

    /** From the rail above the movies, as from any other screen. */
    @Test
    fun aLongBackFromTheRailOverTheMoviesLeadsToTheChannel() {
        openAndPlay()
        toTheMovies()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        back()
        awaitOnTheRail("Films")
        holdBack()
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) && !has(RAIL_TAG) }
        awaitStream(2, LIVE)
        listOf(MOVIES_TAG, CHANNEL_LIST_TAG, QUIT_DIALOG_TAG).forEach { assertFalse(it, has(it)) }
        awaitRefreshesHeldBack()
    }

    @Test
    fun aLongBackFromTheMovieLeadsToTheChannel() {
        openAndPlay()
        playTheMovie()
        holdBack()
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) && !has(MOVIE_SIGN_TAG) }
        awaitStream(3, LIVE)
        listOf(MOVIES_TAG, CHANNEL_LIST_TAG).forEach { assertFalse(it, has(it)) }
        awaitRefreshesHeldBack()
    }

    @Test
    fun aChannelWatchedFromAReminderTakesThePlaceOfTheMovie() {
        openAndPlay()
        playTheMovie()
        runBlocking {
            val channel = graph.channelLists().filterNotNull().first().channels.keys.single()
            val now = Clock.System.now()
            graph.reminders(inUse()).set(channel, ListedProgramme(now - 10.minutes, now + 50.minutes, "Magazine")).await()
        }
        compose.waitUntilExactlyOneExists(isFocused() and hasAnyAncestor(hasTestTag(REMINDER_TAG)), TIMEOUT_MS)
        // A key pressed just as it comes is no answer.
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) && !has(MOVIE_SIGN_TAG) }
        awaitStream(3, LIVE)
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        awaitRefreshesHeldBack()
    }

    /** The channel plays, and the search opened over it is on the page of a movie. */
    private fun findAMovieBesideTheChannel() {
        runBlocking {
            val id = graph.sources.await().all().single().id
            graph.movies.await().write(id, listOf(ReadCategory("21", "Action", 0)), flowOf(ReadMovie("2001", "|FR| Fictive Film", "21", null, "mkv")))
        }
        press(Remote.OK)
        awaitStream(1, LIVE)
        toTheRail()
        repeat(3) { press(Remote.DOWN) }
        awaitOnTheRail("Rechercher")
        press(Remote.OK)
        awaitTag(SEARCH_TEXT_TAG)
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement("fictive")
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performImeAction()
        awaitCursor("Fictive Film")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
    }

    /** The search is not kept when the screens are made again, nor the movie it found: the channel it was opened over plays, not the movies. */
    @Test
    fun aMovieFoundByTheSearchGivesTheChannelBackWhenTheAdultChannelsAreLockedAgain() {
        openTheList()
        showTheAdults()
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(CHANNEL_LIST_TAG), TIMEOUT_MS)
        findAMovieBesideTheChannel()
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, MOVIE)

        leaveAndComeBack()

        assertNull(graph.adults.value)
        awaitStream(3, LIVE)
        awaitRefreshesHeldBack()
        listOf(MOVIES_TAG, MOVIE_SIGN_TAG).forEach { assertFalse(it, has(it)) }
        assertEquals(1, relay.most())
    }

    /** The channel plays on beside the page of the movie, gives way to the movie alone, and is back with the search. */
    @Test
    fun aMovieFoundByTheSearchTakesThePlaceOfTheChannelWhichComesBackWithTheSearch() {
        openTheList()
        findAMovieBesideTheChannel()
        compose.onNodeWithTag(MOVIES_CARD_TAG).assertTextEquals("Fictive Film")
        assertTrue(has(INSET_TAG))
        assertEquals("the channel plays on beside the page", 1 to 1, relay.openedSoFar() to relay.openNow())
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertFalse("asked for beside the channel", DETAILS in app.routes())

        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, MOVIE)
        awaitRefreshesHeldBack()
        back()
        awaitTag(MOVIES_CARD_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        assertFalse(has(INSET_TAG))
        // Played again: what was before the movie is still known.
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        press(Remote.OK)
        awaitStream(3, MOVIE)
        back()
        awaitTag(MOVIES_CARD_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        back()
        awaitCursor("Fictive Film")
        awaitTag(INSET_TAG)
        awaitStream(4, LIVE)
        awaitRefreshesHeldBack()
    }

    /** Opened from the movies, the search plays a movie over them, and gives the channel its own connection as it is watched. */
    @Test
    fun theSearchOfTheMoviesPlaysAMovieThenAChannelOneAtATime() {
        openAndPlay()
        toTheMovies()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        await("Fictive Film")
        press(Remote.UP)
        awaitFocus("Rechercher")
        press(Remote.OK)
        awaitTag(SEARCH_TEXT_TAG)
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement("fictive")
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performImeAction()
        awaitCursor("Fictive Film")
        assertFalse("the channel stays closed, as over the movies", has(INSET_TAG))
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, MOVIE)
        awaitRefreshesHeldBack()
        back()
        awaitTag(MOVIES_CARD_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        back()
        awaitCursor("Fictive Film")
        assertEquals("the channel does not come back beside the search", 2, relay.openedSoFar())

        repeat(2) { back() }
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement("gamma")
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performImeAction()
        awaitCursor("Gamma")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) && !has(SEARCH_TAG) }
        awaitStream(3, LIVE)
        listOf(MOVIES_TAG, CHANNEL_LIST_TAG).forEach { assertFalse(it, has(it)) }
        awaitRefreshesHeldBack()
    }

    /** Left from its search by a long Back, the movies give way to the channel that played before them. */
    @Test
    fun aLongBackFromTheSearchOfTheMoviesLeadsToTheChannel() {
        openAndPlay()
        toTheMovies()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        await("Fictive Film")
        press(Remote.UP)
        awaitFocus("Rechercher")
        press(Remote.OK)
        awaitTag(SEARCH_TEXT_TAG)
        holdBack()
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) && !has(SEARCH_TAG) }
        awaitStream(2, LIVE)
        listOf(MOVIES_TAG, CHANNEL_LIST_TAG, QUIT_DIALOG_TAG).forEach { assertFalse(it, has(it)) }
        awaitRefreshesHeldBack()
    }

    /** The catalogue is long to read, and a movie may be opened before its end: it lets go of its connection first, and is read again after. */
    @Test
    fun aMovieOpenedWhileTheCatalogueIsReadHasTheOnlyConnectionAndTheListKeepsItsPlace() {
        openTheList(isWatched = true)
        val movies = (3_000..3_999).joinToString(",") { """{"stream_id":$it,"name":"Film $it","category_id":"21","container_extension":"mkv"}""" }
        app.answer(CATALOGUE) { app.heldStream(start = "[$movies,") }
        sendOn("/panel/movie/$USER/$PASSWORD/3002.mkv", MOVIE)
        toTheMovies()
        await("Film 3000")
        press(Remote.OK)
        awaitFocus("Film 3000")
        press(Remote.RIGHT, Remote.RIGHT)
        awaitFocus("Film 3002")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        assertEquals("the catalogue is still on its way", 1, relay.openNow())
        app.routes()
        press(Remote.OK)
        awaitRoutes(MOVIE)
        assertEquals(1, relay.openNow())
        assertEquals("the catalogue beside the movie, as the provider saw them", 1, relay.most())
        awaitRefreshesHeldBack()

        app.answer(CATALOGUE, "[$movies]")
        back()
        awaitTag(MOVIES_CARD_TAG)
        awaitRoutes(CATALOGUE)
        assertEquals("the movie beside the catalogue, as the provider saw them", 1, relay.most())
        back()
        awaitFocus("Film 3002")
    }

    /** The movie goes first: the poster on its way lets go of its connection, and none is asked for while it plays. */
    @Test
    fun aMovieOpenedWhileThePostersComeHasTheOnlyConnection() {
        openTheList()
        app.answer(
            CATALOGUE,
            (1..4).joinToString(",", "[", "]") { """{"stream_id":200$it,"name":"Film $it","category_id":"21","container_extension":"mkv","stream_icon":"${relay.url("/poster/$it.jpg")}"}""" },
        )
        (1..4).forEach { app.answer("/poster/$it.jpg") { app.heldStream(start = "x") } }
        toTheMovies()
        awaitTag(MOVIES_LIST_TAG)
        val posters = mutableListOf<String>()
        fun asked() = app.routes().let { routes -> posters += routes.filter { "/poster/" in it }; routes }
        compose.waitUntil(TIMEOUT_MS) { asked(); posters.isNotEmpty() && relay.openNow() == 1 }
        press(Remote.OK)
        awaitFocus("Film 1")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        compose.waitUntil(TIMEOUT_MS) { asked(); posters.size > 1 && relay.openNow() == 1 }
        posters.clear()
        press(Remote.OK)
        val streams = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) { streams += asked().filter { it == MOVIE }; streams.isNotEmpty() && relay.openNow() == 1 }
        awaitRefreshesHeldBack()
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals("a poster beside the movie, as the provider saw them", 1, relay.most())
        asked()
        assertEquals(emptyList<String>(), posters)
    }

    /** What is told of the movie is still on its way as it is played: it lets go of its connection first. */
    @Test
    fun aMoviePlayedWhileItsDetailsComeHasTheOnlyConnection() {
        openTheList(isWatched = true)
        app.answer(DETAILS) { app.heldStream(start = "{") }
        toTheMovies()
        await("Fictive Film")
        press(Remote.OK)
        awaitFocus("Fictive Film")
        assertFalse("asked for by the wall", DETAILS in app.routes())
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        var isAsked = false
        compose.waitUntil(TIMEOUT_MS) { isAsked = isAsked || DETAILS in app.routes(); isAsked && relay.openNow() == 1 }
        press(Remote.OK)
        awaitRoutes(MOVIE)
        assertEquals(1, relay.openNow())
        assertEquals("the details beside the movie, as the provider saw them", 1, relay.most())
        awaitRefreshesHeldBack()

        app.answer(DETAILS, """{"info":{"plot":"A fictive summary."}}""")
        back()
        await("A fictive summary.")
        assertEquals("the movie beside the details, as the provider saw them", 1, relay.most())
    }

    /** The same for one found by the search of the movies, which is there again under its page, then the movies under it. */
    @Test
    fun aMovieFoundFromTheMoviesPlayedWhileItsDetailsComeHasTheOnlyConnection() {
        openTheList(isWatched = true)
        app.answer(DETAILS) { app.heldStream(start = "{") }
        toTheMovies()
        await("Fictive Film")
        press(Remote.UP)
        awaitFocus("Rechercher")
        press(Remote.OK)
        awaitTag(SEARCH_TEXT_TAG)
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement("fictive")
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performImeAction()
        awaitCursor("Fictive Film")
        assertFalse("asked for by the search", DETAILS in app.routes())
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        var isAsked = false
        compose.waitUntil(TIMEOUT_MS) { isAsked = isAsked || DETAILS in app.routes(); isAsked && relay.openNow() == 1 }
        press(Remote.OK)
        awaitRoutes(MOVIE)
        assertEquals(1, relay.openNow())
        assertEquals("the details beside the movie, as the provider saw them", 1, relay.most())
        awaitRefreshesHeldBack()

        app.answer(DETAILS, """{"info":{"plot":"A fictive summary."}}""")
        back()
        await("A fictive summary.")
        assertEquals("the movie beside the details, as the provider saw them", 1, relay.most())
        back()
        awaitCursor("Fictive Film")
        repeat(3) { back() }
        awaitFocus("Rechercher")
        assertTrue(has(MOVIES_TAG))
        assertFalse(has(SEARCH_TAG))
    }

    /** The provider has an adult category and a movie in it, beside the others. */
    private fun withAnAdultCategory() {
        app.answer("/panel/player_api.php#get_vod_categories", """[{"category_id":"21","category_name":"Action"},{"category_id":"22","category_name":"XXX Zeta"}]""")
        app.answer(
            CATALOGUE,
            """[{"stream_id":2001,"name":"Fictive Film","category_id":"21","container_extension":"mkv"},{"stream_id":2002,"name":"XXX Zeta Film","category_id":"22","container_extension":"mkv"}]""",
        )
        sendOn("/panel/movie/$USER/$PASSWORD/2002.mkv", MOVIE)
    }

    private fun showTheAdults() {
        val pass = runBlocking { graph.createPin(inUse(), Pin.of(CODE)!!).await() }
        graph.showAdults(checkNotNull(pass))
        // The screens are made again for it, and their lists are read again: a key sent before the list is in front and has the focus is lost.
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(CHANNEL_LIST_TAG), TIMEOUT_MS)
    }

    private fun theTextIsThere(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** The movie that plays plays on when the screens are made again: once, alone, and not before the app is in front. */
    @Test
    fun theMovieThatPlayedPlaysOnOnceWhenTheAdultChannelsAreLockedAgain() {
        openAndPlay()
        showTheAdults()
        playTheMovie()

        leaveAndComeBack {
            // Behind: nothing is asked for, not the movie, not the channel under it.
            compose.waitForIdle()
            Thread.sleep(500)
            compose.waitForIdle()
            assertEquals("nothing open while the app is away", 0, relay.openNow())
            assertEquals(2, relay.openedSoFar())
        }

        assertNull(graph.adults.value)
        awaitStream(3, MOVIE)
        awaitRefreshesHeldBack()
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals("one more connection, and no channel beside the movie", 3, relay.openedSoFar())
        assertFalse(has(INSET_TAG))
        assertEquals(1, relay.most())
    }

    /** An adult movie is not played again once the adult ones are locked: the movies open on their categories, and nothing plays. */
    @Test
    fun anAdultMovieThatPlayedIsNotPlayedAgainOnceTheAdultChannelsAreLocked() {
        openTheList()
        withAnAdultCategory()
        press(Remote.OK)
        awaitStream(1, LIVE)
        awaitTag(INSET_TAG)
        showTheAdults()
        toTheMovies()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        press(Remote.DOWN)
        awaitFocus("XXX Zeta")
        press(Remote.OK)
        awaitTag(MOVIES_LIST_TAG)
        awaitFocus("XXX Zeta Film")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, MOVIE)

        leaveAndComeBack()

        assertNull(graph.adults.value)
        awaitTag(MOVIES_TAG)
        compose.waitUntil(TIMEOUT_MS) { theTextIsThere("Action") }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertFalse(theTextIsThere("XXX Zeta"))
        assertFalse(has(MOVIE_SIGN_TAG))
        assertEquals("nothing opened again", 2, relay.openedSoFar())
        assertEquals(0, relay.openNow())
    }

    /** The adult categories are there once they are unlocked: the screens are made again for it, and the movies opened again have them. */
    @Test
    fun theAdultCategoriesShowOnceTheyAreUnlocked() {
        openTheList()
        withAnAdultCategory()
        toTheMovies()
        assertFalse(theTextIsThere("XXX Zeta"))

        // The screens are made again for it, which closes the movies; the list is in front, with the focus, when this returns.
        showTheAdults()
        assertFalse(has(MOVIES_TAG))
        toTheMovies()

        compose.waitUntil(TIMEOUT_MS) { theTextIsThere("XXX Zeta") }
    }

    /** [last] is asked for, and the catalogue is not before it. */
    private fun awaitRoutes(last: String) {
        val asked = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) {
            asked += app.routes()
            last in asked
        }
        assertEquals(listOf(last), asked.filter { it == CATALOGUE || it == MOVIE })
    }

    private companion object {
        const val CATALOGUE = "/panel/player_api.php#get_vod_streams"
        const val DETAILS = "/panel/player_api.php#get_vod_info"
        const val LIVE = "/sent-on/live.ts"
        const val MOVIE = "/sent-on/movie.mkv"
    }
}
