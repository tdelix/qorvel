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
import io.github.zimbrel.qorvel.core.device.ShownSourceStore
import io.github.zimbrel.qorvel.core.overlay.ChildSources
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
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
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.reminders.REMINDER_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.sources.SOURCES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import io.ktor.utils.io.toByteArray
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

    /**
     * @param isWatched its panel is behind the relay too, the requests for its lists seen as its streams are.
     * @param hasAnother each source has its list, and there is a second one, whose channel is Alpha.
     */
    private fun openTheList(isWatched: Boolean = false, maxConnections: Int = 1, hasAnother: Boolean = false) {
        graph = if (hasAnother) app.start(isListPerSource = true) else app.start()
        connections = WatchedConnections(app.server.port)
        app.serveXtream()
        app.answer("/panel/player_api.php", """{"user_info":{"auth":1,"status":"Active","max_connections":"$maxConnections"}}""")
        app.answer("/panel/player_api.php#get_vod_categories", """[{"category_id":"21","category_name":"Action"}]""")
        app.answer("/panel/player_api.php#get_vod_streams", """[{"stream_id":2001,"name":"Fictive Film","category_id":"21","container_extension":"mkv"}]""")
        if (hasAnother) {
            app.answer("/panel/player_api.php#get_live_streams", """[{"stream_id":7,"name":"Gamma","category_id":"1"},{"stream_id":8,"name":"Zeta","category_id":"1"}]""")
            // A provider that fails is asked nothing more for a while.
            app.answer(SHORT_GUIDE, """{"epg_listings":[]}""")
        }
        sendOn("/panel/live/$USER/$PASSWORD/7.ts", LIVE)
        sendOn("/panel/movie/$USER/$PASSWORD/2001.mkv", MOVIE)
        runBlocking {
            val resolved = SourceEntry.Xtream(if (isWatched) relay.url("/panel") else app.address("/panel"), USER, PASSWORD).resolve()
            graph.importer.await().import(graph.sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets))
        }
        if (hasAnother) runBlocking {
            app.answer("/other.m3u", "#EXTM3U\n#EXTINF:-1,Alpha\n${app.address("/alpha.ts")}\n")
            val resolved = SourceEntry.M3u(app.address("/other.m3u")).resolve()
            graph.importer.await().import(graph.sources.await().add("Other", resolved.addresses.single(), resolved.secrets))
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

    /** On the rail, from one entry to another below it. */
    private fun openBelow(entry: String, downs: Int, tag: String) {
        repeat(downs) { press(Remote.DOWN) }
        awaitOnTheRail(entry)
        press(Remote.OK)
        awaitTag(tag)
    }

    private fun assertNothingPlays(opened: Int) {
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        listOf(INSET_TAG, PLAYER_TAG).forEach { assertFalse(it, has(it)) }
        assertEquals("nothing opened again", opened to 0, relay.openedSoFar() to relay.openNow())
        assertFalse(graph.priority.isPlaying)
    }

    /** From the movies to the settings, the channel closed. */
    private fun toTheSettingsFromTheMovies() {
        openAndPlay()
        toTheMovies()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        back()
        awaitOnTheRail("Films")
        openBelow("Réglages", 3, SETTINGS_TAG)
    }

    @Test
    fun theSettingsAndTheSearchOpenedFromTheMoviesPlayNothingUntilTheTvIsGoneBackTo() {
        openAndPlay()
        toTheMovies()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        for ((entry, downs, tag) in listOf(Triple("Rechercher", 2, SEARCH_TAG), Triple("Réglages", 3, SETTINGS_TAG))) {
            back()
            awaitOnTheRail("Films")
            openBelow(entry, downs, tag)
            assertNothingPlays(opened = 1)
            back()
            if (tag == SEARCH_TAG) {
                awaitOnTheRail(entry)
                assertNothingPlays(opened = 1)
                repeat(downs) { press(Remote.UP) }
                awaitOnTheRail("Films")
                press(Remote.OK)
            }
            // The settings give them back at once, where they were left.
            awaitTag(MOVIES_TAG)
            assertNothingPlays(opened = 1)
            awaitFocus("Action")
        }
        back()
        awaitOnTheRail("Films")
        openBelow("Réglages", 3, SETTINGS_TAG)
        back()
        awaitFocus("Action")
        back()
        awaitOnTheRail("Films")
        fromTheRailToTheList()
        awaitCursor("Gamma")
        awaitTag(INSET_TAG)
        awaitStream(2, LIVE)
        awaitRefreshesHeldBack()
    }

    /** The wall beside its categories stays as it was left. */
    @Test
    fun theMoviesUnderTheSettingsAreNotComposedAgain() {
        openTheList()
        assertSeen(MOVIES, setOf("WallPoster")) {
            toTheMovies()
            await("Fictive Film")
        }
        back()
        awaitOnTheRail("Films")
        repeat(3) { press(Remote.DOWN) }
        awaitOnTheRail("Réglages")
        assertLeftAlone(MOVIES, OF_THE_MOVIES)
        back()
        awaitFocus("Action")
        await("Fictive Film")
    }

    @Test
    fun aChannelPlaysOnUnderTheSettingsOpenedFromTheTv() {
        openAndPlay()
        toTheRail()
        openBelow("Réglages", 4, SETTINGS_TAG)
        awaitTag(INSET_TAG)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertEquals("the same connection", 1 to 1, relay.openedSoFar() to relay.openNow())
        awaitRefreshesHeldBack()
    }

    @Test
    fun aShortAbsencePlaysNothingUnderTheSettingsOpenedFromTheMovies() {
        toTheSettingsFromTheMovies()
        leaveAndComeBack()
        awaitTag(SETTINGS_TAG)
        assertNothingPlays(opened = 1)
    }

    /** The form takes the place of the screens, which are made again once it is left. */
    @Test
    fun theFormOfASourceOverTheSettingsOpenedFromTheMoviesPlaysNothingEither() {
        toTheSettingsFromTheMovies()
        awaitFocus("Lecture")
        toSection("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
        awaitTag(SOURCES_TAG)
        awaitFocus("Fictive")
        downTo("Ajouter une source")
        assertNothingPlays(opened = 1)
        press(Remote.OK)
        awaitTag(ADDRESS_FIELD_TAG)
        back()
        awaitTag(SOURCES_TAG)
        awaitFocus("Ajouter une source")
        assertNothingPlays(opened = 1)
        back()
        awaitFocus("Sources et guides")
        back()
        awaitFocus("Profils et sources")
        back()
        // Made again by the form, they are on the same category.
        awaitFocus("Action")
        assertTrue(has(MOVIES_TAG))
        assertNothingPlays(opened = 1)
        back()
        awaitOnTheRail("Films")
        fromTheRailToTheList()
        awaitStream(2, LIVE)
    }

    @Test
    fun aLongBackFromTheSettingsOpenedFromTheMoviesLeadsToTheChannel() {
        toTheSettingsFromTheMovies()
        holdBack()
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) && !has(SETTINGS_TAG) }
        awaitStream(2, LIVE)
        assertFalse(has(CHANNEL_LIST_TAG))
        awaitRefreshesHeldBack()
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
    fun aMovieOpenedWhileThePostersComeHasTheOnlyConnection() = aMovieOpenedWhileThePostersCome(maxConnections = 1)

    /** A source that allows three connections is no reason for a poster to ask beside the movie: none is asked for while it plays. */
    @Test
    fun aMovieOpenedWhileThePostersComeHasTheOnlyConnectionWhateverTheSourceAllows() = aMovieOpenedWhileThePostersCome(maxConnections = 3)

    private fun aMovieOpenedWhileThePostersCome(maxConnections: Int) {
        openTheList(maxConnections = maxConnections)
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
        compose.mainClock.advanceTimeBy(30_000)
        assertEquals("a poster beside the movie, as the provider saw them", 1, relay.most())
        asked()
        assertEquals(emptyList<String>(), posters)
    }

    /** The film comes back as it was, its posters from the disk: none of those already seen is asked for again. */
    @Test
    fun aFilmThatCameBackAsksNoPosterItHadSeen() {
        openTheList()
        app.answer(
            CATALOGUE,
            (1..3).joinToString(",", "[", "]") { """{"stream_id":200$it,"name":"Film $it","category_id":"21","container_extension":"mkv","stream_icon":"${app.address("/poster/$it.jpg")}"}""" },
        )
        val picture = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(200, 300, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        (1..3).forEach { app.answer("/poster/$it.jpg") { io.github.zimbrel.qorvel.tv.logo.imageResponse(picture) } }
        toTheMovies()
        awaitTag(MOVIES_LIST_TAG)
        val posters = mutableSetOf<String>()
        fun asked() = app.routes().let { routes -> posters += routes.filter { "/poster/" in it }; routes }
        compose.waitUntil(TIMEOUT_MS) { asked(); posters.size == 3 }
        press(Remote.OK)
        awaitFocus("Film 1")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(1, MOVIE)
        back()
        awaitTag(MOVIES_CARD_TAG)
        back()
        awaitTag(MOVIES_LIST_TAG)
        awaitFocus("Film 1")
        posters.clear()
        compose.mainClock.advanceTimeBy(30_000)
        asked()
        assertEquals("the posters come from the disk", emptySet<String>(), posters)
    }

    /** As the short guide does: its connection would wait beside the stream for the next one, minutes long. */
    @Test
    fun aRequestThatEndsWhileAChannelPlaysLeavesTheStreamAlone() {
        openTheList(isWatched = true)
        val programmes = "/panel/player_api.php#get_short_epg"
        app.answer(programmes, """{"epg_listings":[]}""")
        fun ask() = runBlocking { graph.net.get(relay.url("/panel/player_api.php?action=get_short_epg")) { it.toByteArray().size } }
        ask()
        assertEquals("nothing plays: it waits for the next request", 1, relay.openNow())
        press(Remote.OK)
        val asked = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) {
            asked += app.routes()
            LIVE in asked && graph.priority.isPlaying && relay.openNow() == 1
        }
        val opened = relay.openedSoFar()

        assertTrue(ask() > 0)

        assertEquals("on a connection of its own", opened + 1, relay.openedSoFar())
        // Not by the clock of the screen: the stream, which sends nothing, would be asked for again as it goes by.
        val until = System.nanoTime() + 2_000_000_000
        while (relay.openNow() != 1 && System.nanoTime() < until) Thread.sleep(10)
        assertEquals("one that waits beside the stream", 1, relay.openNow())
        asked += app.routes()
        assertEquals("the stream went on", 1, asked.count { it == LIVE })
    }

    /** The connection its details came by waits for the next request, and would be open beside the movie. */
    @Test
    fun aMoviePlayedOnceItsDetailsCameHasTheOnlyConnection() {
        openTheList(isWatched = true)
        app.answer(DETAILS, """{"info":{"plot":"A fictive summary."}}""")
        toTheMovies()
        await("Fictive Film")
        press(Remote.OK)
        awaitFocus("Fictive Film")
        press(Remote.OK)
        await("A fictive summary.")
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(MOVIES_PLAY_TAG), TIMEOUT_MS)
        assertEquals("the one of the details, idle", 1, relay.openNow())
        app.routes()
        press(Remote.OK)
        awaitRoutes(MOVIE)
        compose.waitUntil(TIMEOUT_MS) { graph.priority.isPlaying }
        assertEquals("an idle one beside the movie, as the provider saw them", 1, relay.most())
        assertEquals(1, relay.openNow())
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

    /** The same for one found by the search, which is there again under its page. */
    @Test
    fun aMovieFoundPlayedWhileItsDetailsComeHasTheOnlyConnection() {
        openTheList(isWatched = true)
        app.answer(DETAILS) { app.heldStream(start = "{") }
        toTheMovies()
        await("Fictive Film")
        press(Remote.LEFT)
        awaitOnTheRail("Films")
        press(Remote.DOWN, Remote.DOWN)
        awaitOnTheRail("Rechercher")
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

    private fun assertTheRailHasNoMovies() {
        toTheRail()
        awaitOnTheRail("TV")
        listOf("Films", "Séries").forEach { assertFalse(it, theTextIsThere(it)) }
    }

    /** A child is shown no movie: the one that plays stops where it was, and the channel it took the place of is back. */
    @Test
    fun aMovieStopsOnceTheProfileIsMadeAChildsElsewhere() {
        openAndPlay()
        playTheMovie()
        val (profile, source) = inUse() to runBlocking { graph.sources.await().all().single().id }
        runBlocking { graph.keepMovieResume(profile, source, "2001", 1_500_000, 2_400_000) }

        makeItAChildElsewhere()

        compose.waitUntil(TIMEOUT_MS) { !has(MOVIE_SIGN_TAG) }
        awaitStream(3, LIVE)
        awaitRefreshesHeldBack()
        awaitCursor("Gamma")
        listOf(MOVIES_TAG, MOVIES_LIST_TAG, MOVIES_CARD_TAG).forEach { assertFalse(it, has(it)) }
        assertEquals("it can be gone on with", 1_500_000L, runBlocking { graph.movieResume(profile, source, "2001") }?.positionMs)
        assertTheRailHasNoMovies()
    }

    @Test
    fun aMovieFoundByTheSearchStopsOnceTheProfileIsMadeAChildsElsewhere() {
        openTheList()
        findAMovieBesideTheChannel()
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, MOVIE)

        makeItAChildElsewhere()

        compose.waitUntil(TIMEOUT_MS) { !has(MOVIE_SIGN_TAG) }
        awaitStream(3, LIVE)
        awaitCursor("Gamma")
        listOf(MOVIES_CARD_TAG, SEARCH_TAG).forEach { assertFalse(it, has(it)) }
        assertTheRailHasNoMovies()
    }

    /** A child may watch it: its stream is not even asked for again. */
    @Test
    fun aChannelPlaysOnOnceTheProfileIsMadeAChildsElsewhere() {
        openAndPlay()
        makeItAChildElsewhere()
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertTrue(has(INSET_TAG))
        assertEquals("the same connection", 1 to 1, relay.openedSoFar() to relay.openNow())
        awaitRefreshesHeldBack()
        assertTheRailHasNoMovies()
    }

    /** What a parent answers elsewhere of each source, by name, for the profile in use. */
    private fun answerForAChild(isAllowed: Map<String, Boolean>) = runBlocking {
        val record = OverlayRecord.ChildAnswers(inUse()).encode()
        val answers = graph.sources.await().all().map { source ->
            OverlayField(record, ChildSources.fieldOf(source.id), OverlayValue.Integer(if (isAllowed.getValue(source.name)) 1 else 0), Hlc(app.clock.now().toEpochMilliseconds(), 0, "another-device"))
        }
        graph.overlay.await().merge(answers).let { assertTrue("$it", it is HlcResult.Issued) }
    }

    /** The movie plays over a channel of a source that the profile is refused, the other one being allowed: both only tell once it is a child's. */
    private fun playTheMovieOfASourceToBeRefused() {
        openTheList(hasAnother = true)
        runBlocking { graph.channelLists().filterNotNull().first { its -> its.others.isNotEmpty() && its.ofEverySource.all { it.isCurrent && it.channels.isNotEmpty() } } }
        press(Remote.OK)
        awaitStream(1, LIVE)
        playTheMovie()
        answerForAChild(isAllowed = mapOf("Fictive" to false, "Other" to true))
        compose.waitForIdle()
        app.routes()
    }

    private fun assertNothingIsAskedOfTheRefusedSource() {
        compose.mainClock.advanceTimeBy(5_000)
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals("its streams", 2 to 0, relay.openedSoFar() to relay.openNow())
        assertEquals(emptyList<String>(), app.routes().filter { it.startsWith("/panel") || it.startsWith("/sent-on") })
    }

    @Test
    fun aMovieStoppedForAChildAsksNothingOfTheSourceItIsRefused() {
        playTheMovieOfASourceToBeRefused()
        makeItAChildElsewhere()
        compose.waitUntil(TIMEOUT_MS) { !has(MOVIE_SIGN_TAG) }
        awaitCursor("Alpha")
        assertNothingIsAskedOfTheRefusedSource()
    }

    /** What the child may be shown is read after it is known to be a child: what an adult was shown does not count until then. */
    @Test
    fun aMovieStoppedForAChildAsksNothingBeforeItsSourcesAreRead() {
        playTheMovieOfASourceToBeRefused()
        val read = CountDownLatch(1)
        app.beforeTransaction = { if (Throwable().stackTrace.any { it.className.startsWith(ShownSourceStore::class.java.name) }) read.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        try {
            makeItAChildElsewhere()
            compose.waitUntil(TIMEOUT_MS) { !has(MOVIE_SIGN_TAG) }
            assertNothingIsAskedOfTheRefusedSource()
        } finally {
            read.countDown()
            app.beforeTransaction = {}
        }
        awaitCursor("Alpha")
        assertNothingIsAskedOfTheRefusedSource()
    }

    /** What the providers say is on is asked for the channel under the cursor: nobody knows yet that the child may be shown that one. */
    @Test
    fun theProviderIsNotAskedWhatIsOnForAChildBeforeItsSourcesAreRead() {
        openTheList(hasAnother = true)
        val asked = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) {
            asked += app.routes()
            SHORT_GUIDE in asked
        }
        answerForAChild(isAllowed = mapOf("Fictive" to false, "Other" to true))
        val read = CountDownLatch(1)
        // The list of the adult stays on the screen.
        app.beforeQuery = { sql -> if ("CROSS JOIN source" in sql) read.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        app.beforeTransaction = { if (Throwable().stackTrace.any { it.className.startsWith(ShownSourceStore::class.java.name) }) read.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        try {
            app.routes()
            makeItAChildElsewhere()
            press(Remote.DOWN)
            awaitCursor("Zeta")
            compose.mainClock.advanceTimeBy(5_000)
            Thread.sleep(3_000)
            compose.waitForIdle()
            assertEquals(emptyList<String>(), app.routes().filter { it.startsWith("/panel") })
        } finally {
            read.countDown()
            app.beforeQuery = {}
            app.beforeTransaction = {}
        }
        awaitCursor("Alpha")
        assertEquals(emptyList<String>(), app.routes().filter { it.startsWith("/panel") })
    }

    private companion object {
        const val SHORT_GUIDE = "/panel/player_api.php#get_short_epg"
        const val CATALOGUE = "/panel/player_api.php#get_vod_streams"
        const val DETAILS = "/panel/player_api.php#get_vod_info"
        const val LIVE = "/sent-on/live.ts"
        const val MOVIE = "/sent-on/movie.mkv"
        const val MOVIES = "io.github.zimbrel.qorvel.tv.movies."
        val OF_THE_MOVIES = setOf("CategoryLines", "Movies", "Header", "MoviesWall", "WallPoster", "WallTitle")
    }
}
