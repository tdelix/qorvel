package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.input.key.Key
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.movies.MovieScreenState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The series in the window of the PC, as [DesktopMoviesTest] has the movies. */
class DesktopSeriesTest {
    private val provider = MovieProvider()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } })

    private val movie get() = window.session.playing.movie
    private val engine get() = engines.last()
    private val busy get() = engines.count { it.state.value != PlaybackState.Idle }

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    private fun openThePage() {
        window.launch(provider.source)
        window.waitFor("a channel plays") { engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
        window.menu(3)
        window.capture("series-1280")
        window.click("Alpha Harbour")
        window.waitFor("its page") { window.shows("Lire S1 E1") }
        window.capture("series-page-1280")
    }

    private fun openTheEpisode() {
        openThePage()
        window.click("Lire S1 E1")
        window.waitFor("it plays") { movie.session?.state?.value == MovieScreenState.PLAYING }
        engine.durationMs = 2_880_000
        engine.isSeekable = true
        window.moment()
    }

    @Test
    fun anEntryOfTheMenuIsNotKeptAsTheLastTabChosen() {
        openThePage()
        window.moment()
        assertEquals(MainEntry.MOVIES, runBlocking { window.session.data.lastCatalogue() })
    }

    @Test
    fun anEpisodePlaysOnceTheChannelIsClosedAndTheNextOneWaitsForTheKeys() {
        openTheEpisode()
        assertNull(window.session.playing.live.session)
        assertEquals(1, busy)
        assertTrue(engine.item!!.url.endsWith("/4001.mkv"))
        window.press(Key.F, 'f')
        window.waitFor("the whole screen") { window.isWhole }
        engine.positionMs = 2_870_000
        repeat(3) { window.moment() }
        window.onUi { engine.end() }
        window.waitFor("proposed in the window") { window.shows("Lire l’épisode suivant") && !window.isWhole }
        window.capture("series-next-1280")
        repeat(3) { window.moment() }
        assertEquals(0, busy, "nothing opens by itself")
        window.press(Key.Enter)
        window.waitFor("it plays") { movie.session?.state?.value == MovieScreenState.PLAYING }
        assertTrue(engine.item!!.url.endsWith("/4002.mkv"))
        assertEquals(1, busy)
        assertEquals(1, provider.asked.count { it == "get_series_info" })
    }

    @Test
    fun minimisedTheEpisodeStopsAndGoesOnFromThereOnceShownAgain() {
        openTheEpisode()
        engine.positionMs = 600_000
        repeat(3) { window.moment() }
        window.onUi { window.session.inFront(false) }
        assertEquals(0, busy, "at once")
        val before = engines.size
        window.onUi { window.session.inFront(true) }
        window.waitFor("it plays again") { engines.size > before && engine.state.value == PlaybackState.Playing }
        assertEquals(600_000L, engine.item?.startMs)
        window.press(Key.Escape)
        window.waitFor("its page") { movie.session == null && window.shows("Reprendre S1 E1") }
    }

    @Test
    fun aSeriesFoundOpensOnItsPageAndBackReturnsToTheSearch() {
        openThePage()
        window.press(Key.Escape)
        window.menu(4)
        window.type("harb")
        window.waitFor("found") { window.has("Beta Harbour") }
        window.click("Beta Harbour")
        window.waitFor("its page") { window.shows("Lire S1 E1") }
        window.press(Key.Escape)
        window.waitFor("the search as it was") { window.typed() == "harb" && window.has("Beta Harbour") }
    }

    /** A child is shown no series: the episode that plays stops where it was, and the TV takes the place of the catalogue. */
    @Test
    fun anEpisodeStopsOnceTheProfileIsMadeAChildsElsewhere() {
        openTheEpisode()
        engine.positionMs = 600_000
        repeat(3) { window.moment() }
        val its = engine
        val profile = window.makeItAChildElsewhere()
        window.waitFor("the channel plays") { movie.session == null && window.session.playing.live.session != null && engine !== its && engine.state.value == PlaybackState.Playing }
        assertEquals(1, busy)
        val resumes = runBlocking { window.session.data.database.await() }.episodeResumeQueries
        window.waitFor("where it was is written") { resumes.selectByProfile(profile).executeAsOneOrNull()?.position_ms == 600_000L }
        assertFalse(window.onUi { window.has("Séries") || window.has("Alpha Harbour") })
    }
}
