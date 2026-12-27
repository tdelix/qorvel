package io.github.zimbrel.qorvel.mobile

import android.view.Surface
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.live.AsideForRefresh
import io.github.zimbrel.qorvel.ui.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A refresh the viewer asks for while a movie plays, over a simulated engine: `AsideForRefreshTest` of :ui-app has the channels. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class MovieAsideForRefreshTest {
    private val engine = FakePlaybackEngine<Surface>()

    /** What the engine did as the download began. */
    private val duringDownload = mutableListOf<PlaybackState>()
    private var waitedClosed = 0
    private lateinit var aside: AsideForRefresh

    private fun TestScope.refresh(source: String) = backgroundScope.launch {
        aside.during(setOf(source)) {
            duringDownload += engine.state.value
            delay(5.seconds)
        }
    }.also { runCurrent() }

    /** [refreshed] is the source refreshed while a movie of "s" plays. */
    private fun TestScope.refreshesBesideAMovie(refreshed: String): MobileMovie {
        lateinit var movies: MobileMovie
        aside = AsideForRefresh(backgroundScope, { null }, { 1L }, { waitedClosed++ }, { movies.session })
        val source = MoviePlayerSource({ movie, from -> aside.before(Channel("s", movie.key)); PlaybackItem("http://stream.invalid/movie", startMs = from) }, { _, _, _ -> }, {}, { null })
        movies = MobileMovie(backgroundScope, { engine }, { source }, { awaitCancellation() }, {})
        movies.open(MovieTitle("s", MovieEntry("2001", "Fictive Film", null, "mkv")), 600_000)
        runCurrent()
        assertEquals(PlaybackState.Playing, engine.state.value)
        refresh(refreshed)
        return movies
    }

    /** An account may allow one connection, for a movie as for a channel. */
    @Test
    fun aMovieStopsForTheRefreshOfItsSourceThenGoesOnFromWhereItWas() = runTest {
        val movies = refreshesBesideAMovie("s")
        assertEquals("closed before the download", listOf<PlaybackState>(PlaybackState.Idle), duringDownload)
        assertEquals(1, waitedClosed)
        advanceTimeBy(4.seconds)
        assertEquals("nothing is opened meanwhile", 1, engine.preparations)

        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals("opened once more, where it was", 2 to 600_000L, engine.preparations to engine.item?.startMs)
        assertTrue("it is not left", movies.session != null)
    }

    @Test
    fun aMovieOfAnotherSourcePlaysOn() = runTest {
        refreshesBesideAMovie("t")
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(listOf<PlaybackState>(PlaybackState.Playing), duringDownload)
        assertEquals("never opened again", 1, engine.preparations)
    }
}
