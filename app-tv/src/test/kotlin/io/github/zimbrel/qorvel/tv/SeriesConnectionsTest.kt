package io.github.zimbrel.qorvel.tv

import android.view.Surface
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadSeries
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.movies.MOVIES_LIST_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIES_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIE_SIGN_TAG
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.series.NEXT_EPISODE_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_CARD_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
 * From a channel to an episode and back, over the whole app, as [MovieConnectionsTest] does for the movies: the provider never sees two
 * connections at once. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class SeriesConnectionsTest : ProfilesAppTest() {

    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)

    @After
    fun closeRelay() {
        connections?.close()
    }

    /** @param isWatched its panel is behind the relay too, the requests for its lists seen as its streams are. */
    private fun openTheList(isWatched: Boolean = false) {
        graph = app.start()
        connections = WatchedConnections(app.server.port)
        app.serveXtream()
        app.answer("/panel/player_api.php#get_vod_categories", """[{"category_id":"21","category_name":"Action"}]""")
        app.answer("/panel/player_api.php#get_vod_streams", """[{"stream_id":2001,"name":"Fictive Film","category_id":"21","container_extension":"mkv"}]""")
        app.answer("/panel/player_api.php#get_series_categories", """[{"category_id":"31","category_name":"Policiers"}]""")
        app.answer("/panel/player_api.php#get_series", """[{"series_id":3001,"name":"Fictive Series","category_id":"31"}]""")
        app.answer(EPISODES, ONE_EPISODE)
        sendOn("/panel/live/$USER/$PASSWORD/7.ts", LIVE)
        sendOn("/panel/series/$USER/$PASSWORD/4001.mkv", EPISODE)
        runBlocking {
            val resolved = SourceEntry.Xtream(if (isWatched) relay.url("/panel") else app.address("/panel"), USER, PASSWORD).resolve()
            graph.importer.await().import(graph.sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets))
        }
        show()
        awaitCursor("Gamma")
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
            streams += app.routes().filter { it == LIVE || it == EPISODE }
            relay.openedSoFar() == count && relay.openNow() == 1 && streams.size == count
        }
        assertEquals(path, streams.last())
        assertEquals("streams open at once, as the provider saw them", 1, relay.most())
    }

    private fun toTheSeries() {
        toTheRail()
        press(Remote.DOWN, Remote.DOWN)
        awaitOnTheRail("Séries")
        press(Remote.OK)
        awaitTag(SERIES_TAG)
        awaitFocus("Policiers")
    }

    private fun toTheEpisode() {
        press(Remote.OK)
        awaitTag(MOVIES_LIST_TAG)
        awaitFocus("Fictive Series")
        press(Remote.OK)
        awaitFocus("Lire S1 E1")
    }

    /** A refresh is one more connection to the provider of what plays. */
    private fun awaitRefreshesHeldBack() {
        compose.waitUntil(TIMEOUT_MS) { graph.priority.isPlaying }
        compose.waitForIdle()
        assertTrue("the refreshes run beside what plays", graph.priority.isPlaying)
    }

    @Test
    fun fromTheChannelToAnEpisodeAndBackOneStreamAtATime() {
        openTheList()
        press(Remote.OK)
        awaitStream(1, LIVE)
        awaitTag(INSET_TAG)
        toTheSeries()
        // Gone before any episode is asked for.
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        toTheEpisode()
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, EPISODE)
        awaitRefreshesHeldBack()
        back()
        awaitTag(SERIES_CARD_TAG)
        awaitFocus("Lire S1 E1")
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        repeat(3) { back(); compose.waitForIdle() }
        awaitOnTheRail("Séries")
        assertEquals("nothing plays over the series", 2, relay.openedSoFar())

        // By the movies, it is still the channel that comes back.
        press(Remote.UP, Remote.OK)
        awaitTag(MOVIES_TAG)
        awaitFocus("Action")
        assertFalse(has(SERIES_TAG))
        back()
        awaitOnTheRail("Films")
        assertEquals("nothing plays over the movies", 2, relay.openedSoFar())
        fromTheRailToTheList()
        awaitCursor("Gamma")
        assertTrue(has(INSET_TAG))
        awaitStream(3, LIVE)
        awaitRefreshesHeldBack()
    }

    /** The series open again on their categories, with nothing that plays, and the channel comes back as they are left. */
    @Test
    fun theSeriesOpenAgainOverTheChannelWhenTheAdultChannelsAreLockedAgain() {
        openTheList()
        val pass = runBlocking { graph.createPin(inUse(), checkNotNull(Pin.of(CODE))).await() }
        graph.showAdults(checkNotNull(pass))
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(CHANNEL_LIST_TAG), TIMEOUT_MS)
        press(Remote.OK)
        awaitStream(1, LIVE)
        toTheSeries()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        toTheEpisode()
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, EPISODE)

        leaveAndComeBack()

        assertNull(graph.adults.value)
        awaitTag(SERIES_TAG)
        awaitFocus("Policiers")
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        listOf(MOVIE_SIGN_TAG, INSET_TAG).forEach { assertFalse(it, has(it)) }
        assertEquals("nothing opened again", 2 to 0, relay.openedSoFar() to relay.openNow())
        back()
        awaitOnTheRail("Séries")
        fromTheRailToTheList()
        awaitStream(3, LIVE)
        awaitRefreshesHeldBack()
    }

    @Test
    fun aLongBackFromTheEpisodeLeadsToTheChannel() {
        openTheList()
        press(Remote.OK)
        awaitStream(1, LIVE)
        toTheSeries()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        toTheEpisode()
        press(Remote.OK)
        awaitStream(2, EPISODE)
        holdBack()
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) && !has(MOVIE_SIGN_TAG) }
        awaitStream(3, LIVE)
        assertFalse(has(SERIES_TAG))
        awaitRefreshesHeldBack()
    }

    /** Its episodes, kept from the day before, are asked for again behind it: the one that is opened has the only connection. */
    @Test
    fun anEpisodeOpenedWhileTheyAreReadAgainHasTheOnlyConnection() {
        openTheList(isWatched = true)
        toTheSeries()
        toTheEpisode()
        back()
        awaitFocus("Fictive Series")
        val source = runBlocking { graph.sources.await().all().single().id }
        runBlocking { graph.series.await().expire(source) }
        app.answer(EPISODES) { app.heldStream(start = "{") }
        app.routes()
        press(Remote.OK)
        awaitFocus("Lire S1 E1")
        compose.waitUntil(TIMEOUT_MS) { EPISODES in app.routes() && relay.openNow() == 1 }
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { EPISODE in app.routes() && relay.openNow() == 1 }
        assertEquals("the episodes beside the one that plays, as the provider saw them", 1, relay.most())
        awaitRefreshesHeldBack()
    }

    /** [path] is asked for from now on, and is the only connection. */
    private fun awaitOpen(path: String) {
        var isAsked = false
        compose.waitUntil(TIMEOUT_MS) { isAsked = isAsked || path in app.routes(); isAsked && relay.openNow() == 1 }
    }

    /** The channel gives way to the page of the series, which asks for its episodes, and is back with the search. */
    @Test
    fun aSeriesFoundByTheSearchTakesThePlaceOfTheChannelWhichComesBackWithTheSearch() {
        openTheList()
        // The streams open as the episodes are asked for, those closed a moment ago left out as the relay does.
        val beside = CopyOnWriteArrayList<Int>()
        app.answer(EPISODES) {
            Thread.sleep(50)
            beside += relay.openNow()
            MockResponse.Builder().body(ONE_EPISODE).build()
        }
        runBlocking {
            val id = graph.sources.await().all().single().id
            graph.series.await().write(id, listOf(ReadCategory("31", "Policiers", 0)), flowOf(ReadSeries("3001", "Fictive Series", "31", null)))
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
        awaitCursor("Fictive Series")
        assertTrue(has(INSET_TAG))
        assertEquals("asked for beside the channel", emptyList<Int>(), beside)
        press(Remote.OK)
        awaitFocus("Lire S1 E1")
        assertFalse(has(INSET_TAG))
        assertEquals("the channel is closed first", listOf(0), beside)
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, EPISODE)
        awaitRefreshesHeldBack()
        back()
        awaitFocus("Lire S1 E1")
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        back()
        awaitCursor("Fictive Series")
        awaitTag(INSET_TAG)
        awaitStream(3, LIVE)
        awaitRefreshesHeldBack()
    }

    /** [real] opens the connections; what it prepares plays at once, and ends at [end], its connection still open. */
    private class EndingEngine(private val real: PlaybackEngine<Surface>) : PlaybackEngine<Surface> by real {
        private val now = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
        override val state: StateFlow<PlaybackState> = now

        /** Its stream does not say how long it is: its end is that of the episode. */
        override val durationMs: Long? get() = null

        override fun prepare(item: PlaybackItem) {
            real.prepare(item)
            now.value = PlaybackState.Preparing
        }

        override fun play() {
            now.value = PlaybackState.Playing
        }

        fun end() {
            now.value = PlaybackState.Idle
        }

        override fun stop() {
            real.stop()
            now.value = PlaybackState.Idle
        }
    }

    /** The one that ended gives its connection back before the next one is even chosen, and nothing opens until then. */
    @Test
    fun theNextEpisodeOpensOnceTheOneThatEndedIsClosed() {
        openTheList()
        app.answer(EPISODES, ONE_EPISODE.replace("}]}}", """},{"id":"4002","episode_num":2,"title":"Le second","container_extension":"mkv","season":1}]}}"""))
        sendOn("/panel/series/$USER/$PASSWORD/4002.mkv", SECOND_EPISODE)
        val engines = CopyOnWriteArrayList<EndingEngine>()
        graph.engineIn = { context -> EndingEngine(graph.liveEngine(context)).also { engines += it } }
        toTheSeries()
        press(Remote.OK)
        awaitTag(MOVIES_LIST_TAG)
        awaitFocus("Fictive Series")
        press(Remote.OK)
        awaitFocus("Lire S1 E1")
        val before = engines.size
        app.routes()
        press(Remote.OK)
        awaitOpen(EPISODE)
        val opened = relay.openedSoFar()
        compose.runOnIdle { engines[before].end() }
        awaitTag(NEXT_EPISODE_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        awaitFocus("Lire l’épisode suivant")
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForIdle()
        assertEquals("opened without the viewer", opened, relay.openedSoFar())
        assertFalse(graph.priority.isPlaying)
        press(Remote.OK)
        awaitOpen(SECOND_EPISODE)
        assertEquals(opened + 1, relay.openedSoFar())
        assertEquals("the next one beside the one that ended, as the provider saw them", 1, relay.most())
        awaitRefreshesHeldBack()
    }

    /** A child is shown no series: the episode that plays stops, and the channel it took the place of is back. */
    @Test
    fun anEpisodeStopsOnceTheProfileIsMadeAChildsElsewhere() {
        openTheList()
        press(Remote.OK)
        awaitStream(1, LIVE)
        toTheSeries()
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        toTheEpisode()
        press(Remote.OK)
        awaitTag(MOVIE_SIGN_TAG)
        awaitStream(2, EPISODE)

        makeItAChildElsewhere()

        compose.waitUntil(TIMEOUT_MS) { !has(MOVIE_SIGN_TAG) }
        awaitStream(3, LIVE)
        awaitRefreshesHeldBack()
        awaitCursor("Gamma")
        listOf(SERIES_TAG, SERIES_CARD_TAG).forEach { assertFalse(it, has(it)) }
        toTheRail()
        awaitOnTheRail("TV")
        listOf("Films", "Séries").forEach { assertTrue(it, compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isEmpty()) }
    }

    /** What was found before shows until the search is done again: OK on it opens nothing, and the channel beside it plays on. */
    @Test
    fun aSeriesFoundBeforeTheProfileWasMadeAChildsStopsNoChannel() {
        openTheList()
        runBlocking {
            val id = graph.sources.await().all().single().id
            graph.series.await().write(id, listOf(ReadCategory("31", "Policiers", 0)), flowOf(ReadSeries("3001", "Fictive Series", "31", null)))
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
        awaitCursor("Fictive Series")

        // The time the search waits before it looks again does not go by.
        compose.mainClock.autoAdvance = false
        makeItAChildElsewhere()
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        awaitCursor("Fictive Series")
        press(Remote.OK)
        compose.mainClock.autoAdvance = true
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()

        assertFalse(has(SERIES_CARD_TAG))
        assertTrue(has(INSET_TAG))
        assertEquals("the same connection", 1 to 1, relay.openedSoFar() to relay.openNow())
        awaitRefreshesHeldBack()
    }

    private companion object {
        const val ONE_EPISODE = """{"episodes":{"1":[{"id":"4001","episode_num":1,"title":"Le premier","container_extension":"mkv","season":1}]}}"""
        const val EPISODES = "/panel/player_api.php#get_series_info"
        const val LIVE = "/sent-on/live.ts"
        const val EPISODE = "/sent-on/episode.mkv"
        const val SECOND_EPISODE = "/sent-on/second.mkv"
    }
}
