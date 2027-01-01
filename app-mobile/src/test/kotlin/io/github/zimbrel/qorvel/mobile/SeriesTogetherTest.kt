package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.live.MainEntry
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The series through the screens of the app, as [MoviesTogetherTest] has the movies. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class SeriesTogetherTest : OpenedAppTest() {
    private val asked = CopyOnWriteArrayList<String>()

    override suspend fun SourceRegistry.addList(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val action = request.url.queryParameter("action") ?: "user"
                asked += action
                return MockResponse(
                    body = when (action) {
                        "user" -> """{"user_info":{"auth":1,"status":"Active"},"server_info":{}}"""
                        "get_live_categories" -> """[{"category_id":"1","category_name":"News"}]"""
                        "get_live_streams" -> """[{"stream_id":7,"name":"Gamma","category_id":"1"}]"""
                        "get_vod_categories" -> """[{"category_id":"21","category_name":"Action"}]"""
                        "get_vod_streams" -> """[{"stream_id":2001,"name":"Alpha Road","category_id":"21","container_extension":"mkv"}]"""
                        "get_series_categories" -> """[{"category_id":"31","category_name":"Police"},{"category_id":"32","category_name":"XXX"}]"""
                        "get_series" -> """[{"series_id":3001,"name":"Alpha Harbour","category_id":"31"},{"series_id":3002,"name":"Night Harbour","category_id":"32"}]"""
                        "get_series_info" -> """{"info":{"plot":"A fictive harbour."},"episodes":{
                            "1":[{"id":"4001","episode_num":1,"title":"The Quay","container_extension":"mkv","season":1,"info":{"duration_secs":2880}}],
                            "2":[{"id":"4002","episode_num":1,"title":"The Crane","container_extension":"mkv","season":2,"info":{"duration_secs":2880}}]}}"""
                        else -> "[]"
                    },
                )
            }
        }
        server.start()
        val panel = SourceEntry.Xtream(server.url("/").toString(), "fictive-user", "fictive-word").resolve()
        return add("Panel", panel.addresses.single(), panel.secrets)
    }

    private fun click(text: String) {
        compose.onAllNodes(hasText(text) and hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun shows(text: String) = words().any { text in it }

    private val open get() = application.engines.count { it.state.value != PlaybackState.Idle }

    private fun toTheSeries() {
        goTo("Movies")
        // Beside the entry of the menu of the same name.
        compose.onNode(hasText("Series") and isSelectable()).performClick()
        waitFor("the catalogue") { shows("Alpha Harbour") }
    }

    private fun openThePage() {
        toTheSeries()
        click("Alpha Harbour")
        waitFor("its page") { shows("Play S1 E1") && shows("A fictive harbour.") }
    }

    private fun openTheEpisode() {
        openThePage()
        click("Play S1 E1")
        waitFor("it plays") { graph.movie.session != null && engine.state.value == PlaybackState.Playing }
        engine.durationMs = 2_880_000
        engine.isSeekable = true
    }

    private fun goesOnTo(positionMs: Long) {
        engine.positionMs = positionMs
        // The place is read every second.
        repeat(4) { moment() }
    }

    private fun ends() {
        goesOnTo(2_870_000)
        engine.end()
        waitFor("over") { graph.movie.session == null }
    }

    /** Where the series was stopped, as it is kept. */
    private fun kept(): Long? = runBlocking { graph.data.seriesData.shownTo(checkNotNull(graph.data.viewers.current.value))!!.titles.begun.first().singleOrNull()?.resume?.positionMs }

    @Test
    fun anEpisodeStopsOnceTheProfileIsMadeAChildsElsewhere() {
        watch()
        openTheEpisode()
        goesOnTo(600_000)
        val episode = engine
        val profile = checkNotNull(graph.data.viewers.current.value).profile.id
        makeItAChildElsewhere()
        waitFor("the channel plays") { graph.movie.session == null && graph.live.session != null && engine !== episode && engine.state.value == PlaybackState.Playing }
        assertEquals(1, open)
        val resumes = runBlocking { graph.data.database.await() }.episodeResumeQueries
        waitFor("where it was is written") { resumes.selectByProfile(profile).executeAsOneOrNull()?.position_ms == 600_000L }
        assertFalse("${words()}", isInTheMenu("Movies") || shows("Alpha Harbour"))
    }

    @Test
    fun theChannelStopsForTheSeriesAndOneStreamAloneIsOpen() {
        watch()
        val channel = engine
        assertFalse(asked.any { "series" in it })
        openTheEpisode()
        assertEquals("the channel is over", PlaybackState.Idle, channel.state.value)
        assertNull(graph.live.session)
        assertEquals(1, open)
        assertTrue(checkNotNull(engine.item).url.endsWith("/4001.mkv"))
        assertEquals("one request for the page", 1, asked.count { it == "get_series_info" })
        assertFalse("not the adult ones", shows("Night Harbour"))
        compose.onNode(hasText("Back to the channel") and hasClickAction()).performClick()
        waitFor("the channel plays") { graph.live.session != null && engine.state.value == PlaybackState.Playing }
        assertNull(graph.movie.session)
        assertEquals(1, open)
    }

    @Test
    fun theEpisodeEndsAndTheNextOneOfTheNextSeasonWaitsForTheViewer() {
        watch()
        openTheEpisode()
        ends()
        waitFor("proposed") { shows("The episode is over.") && shows("S2 E1") }
        val engines = application.engines.size
        repeat(10) { moment() }
        assertEquals("nothing opens by itself", engines to 0, application.engines.size to open)
        click("Play the next episode")
        waitFor("it plays") { graph.movie.session != null && engine.state.value == PlaybackState.Playing }
        assertTrue(checkNotNull(engine.item).url.endsWith("/4002.mkv"))
        assertEquals(1, open)
        assertEquals("nothing asked again", 1, asked.count { it == "get_series_info" })
    }

    @Test
    fun whatWasProposedGoesAsThePageIsLeft() {
        watch()
        openTheEpisode()
        ends()
        waitFor("proposed") { shows("The episode is over.") }
        back()
        assertNull(graph.movie.ended.value)
        click("Alpha Harbour")
        waitFor("its page") { shows("Play S2 E1") }
        assertFalse(shows("The episode is over."))
    }

    @Test
    fun leftForAnotherAppTheEpisodeGoesOnFromWhereItWasOnItsPage() {
        watch()
        openTheEpisode()
        goesOnTo(600_000)
        controller.pause().stop()
        assertEquals("nothing behind another app", 0, open)
        waitFor("it is written") { kept() == 600_000L }
        val requests = asked.size
        val engines = application.engines.size
        moment()
        assertEquals(requests, asked.size)
        controller.restart().resume()
        waitFor("it plays again") { application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        assertEquals(600_000L, engine.item?.startMs)
        assertTrue(checkNotNull(engine.item).url.endsWith("/4001.mkv"))
        waitFor("on its page") { shows("Alpha Harbour") && shows("S1 E1 · The Quay") }
        assertEquals(1, asked.count { it == "get_series_info" })
    }

    @Test
    fun theSmallWindowHasTheEpisodeAloneAndClosesOnceItIsOver() {
        watch()
        openTheEpisode()
        waitFor("the window may open") { opensByItself }
        val its = engine
        engine.positionMs = 900_000
        goSmall()
        waitFor("it is written") { kept() == 900_000L }
        assertEquals("the picture alone", emptyList<String>(), words())
        comeBack()
        assertTrue(engine === its && its.preparations == 1)
        goSmall()
        its.positionMs = 2_870_000
        moment()
        its.end()
        waitFor("over, the window closes") { graph.movie.session == null && activity.isFinishing }
        assertEquals("nothing follows in it", 0, open)
    }

    @Test
    fun turnedItFillsTheWindowOnTheSameStreamAndItsPageIsAsItWas() {
        watch()
        openTheEpisode()
        val its = engine
        engine.positionMs = 1_200_000
        RuntimeEnvironment.setQualifiers("w740dp-h360dp-land")
        controller.configurationChange()
        waitFor("it is written") { kept() == 1_200_000L }
        assertFalse("the menu is away: ${words()}", shows("Settings"))
        assertTrue(engine === its && its.preparations == 1 && its.state.value == PlaybackState.Playing)
        back()
        waitFor("its page, sideways") { graph.movie.session == null && shows("Resume S1 E1 at 20:00") }
        RuntimeEnvironment.setQualifiers("w360dp-h740dp-port")
        controller.configurationChange()
        waitFor("its page") { shows("Resume S1 E1 at 20:00") && shows("Season 2") }
        assertEquals(1, asked.count { it == "get_series_info" })
    }

    @Test
    fun aSeriesFoundOpensOnItsPageAndBackReturnsToTheSearch() {
        watch()
        toTheSeries()
        goTo("Search")
        waitFor("the search") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("harbour")
        waitFor("it is found") { passes(); shows("Alpha Harbour") }
        assertFalse("not the adult ones", shows("Night Harbour"))
        click("Alpha Harbour")
        waitFor("its page") { shows("Play S1 E1") }
        back()
        waitFor("the search as it was") { shows("Alpha Harbour") && !shows("Play S1 E1") && compose.onAllNodes(hasSetTextAction() and hasText("harbour")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theEntryOfTheMoviesOpensOnTheSeriesOnceTheyWereChosenEvenAtTheNextLaunch() {
        watch()
        toTheSeries()
        goTo("TV")
        goTo("Movies")
        waitFor("the series") { shows("Alpha Harbour") }
        goTo("TV")
        waitFor("the channel") { engine.state.value == PlaybackState.Playing }
        openOnceKilled()
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        moment()
        goTo("Movies")
        waitFor("the series again") { shows("Alpha Harbour") }
    }

    @Test
    fun aTabletHasBothInItsMenu() {
        RuntimeEnvironment.setQualifiers("w840dp-h1200dp")
        watch()
        goTo("Series")
        waitFor("the catalogue") { shows("Alpha Harbour") }
        goTo("Movies")
        waitFor("the movies") { shows("Alpha Road") }
    }

    /** One touched before what was kept is read would take its place. */
    @Test
    fun aTabAloneIsKeptAsTheLastOneChosenNotAnEntryOfTheMenu() {
        RuntimeEnvironment.setQualifiers("w840dp-h1200dp")
        watch()
        goTo("Series")
        waitFor("the catalogue") { shows("Alpha Harbour") }
        moment()
        assertEquals(MainEntry.MOVIES, runBlocking { graph.data.lastCatalogue() })
    }

    @Test
    fun aProfileWithAnAgeCapHasNoSeriesAndWhatPlayedOfThemStops() {
        watch()
        openTheEpisode()
        val id = checkNotNull(graph.data.viewers.current.value).profile.id
        val pin = graph.data.viewers.createPin(checkNotNull(Pin.of("1234")))
        waitFor("the PIN") { pin.isCompleted }
        val cap = graph.data.viewers.source.cap(id, 16, null)
        waitFor("the cap") { cap.isCompleted && !shows("Movies") && !shows("Series") }
        assertNull(graph.movie.session)
        assertNotNull(graph.data.viewers.current.value)
        assertTrue(open <= 1)
    }
}
