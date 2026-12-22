package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
        runBlocking { graph.keepEpisodeResume(inUse(), graph.channelLists().filterNotNull().first().channels.values.first().sourceId, "3001", "4002", 1_500_000, 2_400_000) }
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
