package io.github.zimbrel.qorvel.tv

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
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The series reached from the rail, over the whole app, with a fictive Xtream panel. */
@OptIn(ExperimentalTestApi::class)
class SeriesAppTest : ProfilesAppTest() {

    private fun open() {
        graph = app.start()
        app.serveXtream()
        app.answer("/panel/player_api.php#get_series_categories", """[{"category_id":"31","category_name":"Policiers"},{"category_id":"32","category_name":"Drames"}]""")
        app.answer(
            "/panel/player_api.php#get_series",
            """[{"series_id":3001,"name":"FR - Fictive Series","category_id":"31"},{"series_id":3002,"name":"Autre Série","category_id":"32"}]""",
        )
        app.answer(EPISODES, """{"episodes":{"1":[{"id":"4001","episode_num":1,"title":"Fictive Series - S01E01 - Le premier","container_extension":"mkv","season":1}]}}""")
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
        assertEquals(emptyList<String>(), asked())
        press(Remote.OK)
        awaitFocus("1. Le premier")
        assertEquals(listOf("get_series_info"), asked())
        back()
        awaitFocus("Fictive Series")
        press(Remote.OK)
        awaitFocus("1. Le premier")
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
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForIdle()
        assertEquals(listOf("get_series_info"), asked())
        app.answer(EPISODES, """{"episodes":{"1":[{"id":"4001","episode_num":1,"title":"Le premier","container_extension":"mkv","season":1}]}}""")
        press(Remote.OK)
        awaitFocus("1. Le premier")
        assertEquals(listOf("get_series_info"), asked())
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
        await("À reprendre")
        press(Remote.UP)
        awaitFocus("À reprendre")
        await("Fictive Series")
        press(Remote.RIGHT)
        awaitFocus("Fictive Series")
        press(Remote.OK)
        awaitFocus("2. Le second")
        await("Arrêté à 25:00")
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
        open()
        readTheSeries()
        app.routes()
        toTheSearch()
        search("gamma")
        awaitCursor("Gamma Série")
        assertTrue("an adult one is not found", compose.onAllNodes(hasText("Gamma Nuit")).fetchSemanticsNodes().isEmpty())
        assertEquals(emptyList<String>(), app.routes().filter { "player_api" in it })
        press(Remote.OK)
        awaitFocus("1. Le premier")
        assertFalse(has(SEARCH_TEXT_TAG))
        assertEquals(listOf(EPISODES), app.routes().filter { "player_api" in it })
        back()
        awaitCursor("Gamma Série")
        // The arrow to the start, from the episodes to their season, then out.
        press(Remote.OK)
        awaitFocus("1. Le premier")
        press(Remote.LEFT, Remote.LEFT)
        awaitCursor("Gamma Série")
        assertEquals(emptyList<String>(), app.routes().filter { "player_api" in it })
    }

    /** The line above the categories opens the same search, on the tab of the series: Back gives them back where they were. */
    @Test
    fun theSearchOfTheSeriesIsThatOfTheAppAndLeadsBackToThem() {
        open()
        toTheSeries()
        await("Fictive Series")
        press(Remote.DOWN)
        awaitFocus("Drames")
        press(Remote.UP, Remote.UP)
        awaitFocus("Rechercher")
        app.routes()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SEARCH_TEXT_TAG) }
        assertFalse(has(SERIES_TAG))
        search("serie")
        awaitCursor("Autre Série")
        await("Séries (2)")
        press(Remote.OK)
        awaitFocus("1. Le premier")
        assertEquals("the page alone asks for something", listOf(EPISODES), app.routes().filter { "player_api" in it })
        back()
        awaitCursor("Autre Série")
        repeat(3) { back() }
        awaitFocus("Rechercher")
        assertTrue(has(SERIES_TAG))
        press(Remote.DOWN)
        awaitFocus("Policiers")
        back()
        awaitOnTheRail("Séries")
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

    private companion object {
        const val EPISODES = "/panel/player_api.php#get_series_info"
    }
}
