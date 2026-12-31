package io.github.zimbrel.qorvel.mobile

import android.app.Application
import android.graphics.SurfaceTexture
import android.view.Surface
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.ui.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.ui.movies.MovieScreenState
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The movie of the app from its opening to its close, over simulated engines. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MobileMovieTest {
    private val movie = MovieTitle("source", MovieEntry("2001", "Fictive Film", null, "mkv"))
    private val engines = mutableListOf<FakePlaybackEngine<Surface>>()
    private val events = mutableListOf<String>()
    private val player = MoviePlayerSource({ _, from -> PlaybackItem("http://stream.invalid/1", startMs = from) }, { _, _, _ -> }, {}, { null })

    private fun TestScope.movies() = MobileMovie(
        backgroundScope,
        engineFactory = { events += "engine"; FakePlaybackEngine<Surface>().also { engines += it } },
        playerOf = { player },
        whilePlaying = { events += "holds"; try { awaitCancellation() } finally { events += "gives back" } },
        beforeOpening = { events += "channel closed" },
    )

    @Test
    fun theChannelIsClosedBeforeTheEngineOfTheMovieIsMade() = runTest {
        val movies = movies()
        movies.open(movie, 60_000)
        runCurrent()
        assertEquals(listOf("channel closed", "engine", "holds"), events)
        assertEquals(60_000L, engines.single().item?.startMs)
    }

    @Test
    fun releasedItComesBackWhereItWasAndClosedItDoesNot() = runTest {
        val movies = movies()
        movies.open(movie, 60_000)
        runCurrent()
        movies.session?.showWhole(true)
        movies.release()
        runCurrent()
        assertEquals(PlaybackState.Idle, engines.single().state.value)
        assertEquals("gives back", events.last())
        assertNull(movies.session)
        movies.resume()
        runCurrent()
        assertEquals(60_000L, engines.last().item?.startMs)
        assertTrue(movies.session!!.fullscreen.value)
        movies.resume()
        assertEquals("once", 2, engines.size)
        movies.close()
        movies.resume()
        runCurrent()
        assertNull(movies.session)
        assertEquals(2, engines.size)
    }

    /** The engine is another one, not the movie: it opens for the viewer once, however often it is opened again. */
    @Test
    fun aMovieSeenBeforeTheAppWentBehindIsReconnectedAndOneThatWasNotOpens() = runTest {
        var isSlow = true
        val movies = MobileMovie(
            backgroundScope, engineFactory = { FakePlaybackEngine<Surface>().also { it.loading = isSlow; engines += it } },
            playerOf = { player }, whilePlaying = { awaitCancellation() }, beforeOpening = {},
        )
        fun comesBack(): MovieScreenState? {
            runCurrent()
            movies.release()
            movies.resume()
            return movies.session?.state?.value
        }
        movies.open(movie, 60_000)
        assertEquals(MovieScreenState.OPENING, comesBack())
        isSlow = false
        comesBack()
        isSlow = true
        assertEquals("at once", MovieScreenState.RECONNECTING, comesBack())
        assertEquals("left again before it played", MovieScreenState.RECONNECTING, comesBack())
        movies.close()
        movies.open(movie, 0)
        assertEquals(MovieScreenState.OPENING, movies.session?.state?.value)
    }

    /** As on the TV: they are those of the movie through another app, not of the one opened after, be it the same. */
    @Test
    fun theTracksChosenComeBackWithItAndGoAsItIsClosed() = runTest {
        val movies = movies()
        val french = PlaybackTrack("1", TrackKind.AUDIO, "fr", null)
        val english = PlaybackTrack("2", TrackKind.AUDIO, "en", null)
        val dutch = PlaybackTrack("3", TrackKind.SUBTITLE, "nl", null)
        fun plays(): Map<TrackKind, PlaybackTrack> {
            runCurrent()
            engines.last().setPreferredLanguages(listOf("fr"), listOf("nl"))
            engines.last().offerTracks(listOf(french, english, dutch))
            runCurrent()
            return engines.last().playing.value
        }
        movies.open(movie, 60_000)
        plays()
        movies.session!!.tracks.run { choose(english); turnSubtitlesOff() }
        repeat(2) {
            movies.release()
            movies.resume()
            assertEquals("$it", mapOf(TrackKind.AUDIO to english), plays())
        }
        movies.close()
        movies.open(movie, 60_000)
        assertEquals(mapOf(TrackKind.AUDIO to french, TrackKind.SUBTITLE to dutch), plays())
    }

    /** As for a channel: the view of the next screen may give its own before the one of the last is told that it goes. */
    @Test
    fun theSurfaceLeftDoesNotTakeThatOfTheNextOneAway() = runTest {
        val movies = movies()
        movies.open(movie, 0)
        val (sheet, whole) = List(2) { Surface(SurfaceTexture(0)) }
        movies.bind("sheet", sheet)
        movies.bind("whole", whole)
        movies.unbind("sheet")
        assertSame(whole, engines.single().surface)
        movies.unbind("whole")
        assertNull(engines.single().surface)
    }

    @Test
    fun aSourceThatIsGoneTakesItsMovieWithIt() = runTest {
        val movies = movies()
        movies.open(movie, 0)
        runCurrent()
        movies.forget("another")
        assertTrue(movies.session != null)
        movies.release()
        movies.forget("source")
        movies.resume()
        assertNull(movies.session)
    }

    private fun episode(key: String, series: String = "3001") = MovieTitle("source", MovieEntry(key, "Fictive Series", null, "mkv"), seriesKey = series)

    @Test
    fun overItIsToldUntilAnotherOpensOrTheViewerIsDoneWithIt() = runTest {
        val movies = movies()
        movies.open(episode("1"), 0)
        runCurrent()
        engines.last().durationMs = 2_880_000
        movies.session?.showWhole(true)
        movies.end()
        assertNull(movies.session)
        assertEquals(PlaybackState.Idle, engines.single().state.value)
        assertEquals(episode("1") to true, movies.ended.value?.let { it.movie to it.wasFullscreen })
        movies.resume()
        assertNull("it does not come back by itself", movies.session)

        movies.open(episode("2"), 0)
        assertNull(movies.ended.value)
        assertTrue("as the one before", movies.session!!.fullscreen.value)
        movies.end()
        movies.open(episode("9", series = "3002"), 0)
        assertTrue("another series is another evening", !movies.session!!.fullscreen.value)
        movies.end()
        movies.close()
        assertNull(movies.ended.value)
    }

    @Test
    fun theMoviesAndTheSeriesEachCloseWhatPlaysOfTheOther() = runTest {
        val movies = movies()
        movies.open(episode("1"), 0)
        runCurrent()
        movies.closeOther(series = true)
        assertTrue(movies.session != null)
        movies.closeOther(series = false)
        assertNull(movies.session)
        movies.open(movie, 0)
        movies.closeOther(series = true)
        movies.resume()
        assertNull(movies.session)
        assertTrue(engines.all { it.state.value == PlaybackState.Idle })
    }
}
