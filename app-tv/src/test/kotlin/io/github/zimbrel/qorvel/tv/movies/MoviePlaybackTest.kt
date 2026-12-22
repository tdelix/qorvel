package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How a movie opens, plays, is told and ends, with an engine that plays what the test says, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class MoviePlaybackTest {

    private val movie = ReadMovie("2001", "Fictive Film", "21", null, "mkv")
    private val engine = FakePlaybackEngine<Any>()
    private val events = mutableListOf<String>()
    private var stored: MovieResume? = null
    private lateinit var job: Job

    private fun source(itemOf: suspend (ReadMovie, Long) -> PlaybackItem = { m, from ->
        events += "address ${m.key} from $from"
        PlaybackItem("http://stream.invalid/${m.key}", isRecording = true, startMs = from)
    }) = MoviePlayerSource(
        engine = { error("the engine is given") },
        itemOf = itemOf,
        keep = { m, position, duration ->
            events += "keep ${m.key} $position"
            stored = MovieResume(position, duration, 0)
        },
        forget = { m ->
            events += "forget ${m.key}"
            stored = null
        },
        resumeOf = { stored },
        trackLanguages = emptyFlow(),
    )

    private fun TestScope.start(playback: MoviePlayback) {
        job = backgroundScope.launch { playback.run() }
        runCurrent()
    }

    private fun TestScope.watch(time: Duration) {
        repeat(time.inWholeSeconds.toInt()) {
            engine.positionMs += 1_000
            advanceTimeBy(1.seconds)
            runCurrent()
        }
    }

    @Test
    fun theAddressIsAskedThenTheMovieOpensOnceAtItsStartAndPlays() = runTest {
        val playback = MoviePlayback(engine, source(), movie, startMs = 90_000, testTimeSource)
        start(playback)

        assertEquals(listOf("address 2001 from 90000"), events)
        assertEquals(1, engine.preparations)
        assertEquals(90_000L, engine.item?.startMs)
        assertEquals(true, engine.item?.isRecording)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(MovieScreenState.PLAYING, playback.state.value)
    }

    @Test
    fun whatPlaysIsToldWhileItPlaysAndAtTheEndOfTheScreen() = runTest {
        engine.durationMs = 7_200_000
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        engine.durationMs = 7_200_000
        watch(31.seconds)
        assertEquals(listOf("address 2001 from 0", "keep 2001 30000"), events)

        job.cancel()
        runCurrent()
        assertEquals("keep 2001 31000", events.last())
        events.clear()
        engine.positionMs += 600_000
        advanceTimeBy(600.seconds)
        runCurrent()
        assertEquals("nothing runs once the screen is gone", emptyList<String>(), events)
    }

    @Test
    fun aMovieThatFailsToGiveItsAddressFailsAndOpensNothing() = runTest {
        val playback = MoviePlayback(engine, source { _, _ -> throw java.io.IOException("no address") }, movie, startMs = 0, testTimeSource)
        start(playback)

        assertEquals(MovieScreenState.FAILED, playback.state.value)
        assertEquals(0, engine.preparations)
    }

    @Test
    fun comingBackInFrontOpensAgainFromWhereItStopped() = runTest {
        engine.durationMs = 7_200_000
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        engine.durationMs = 7_200_000
        watch(100.seconds)
        // The app goes behind: the screen cancels the run, then stops the engine.
        job.cancel()
        runCurrent()
        engine.stop()
        assertEquals(100_000L, stored?.positionMs)
        events.clear()

        start(playback)
        assertEquals(listOf("address 2001 from 100000"), events)
        assertEquals(2, engine.preparations)
        assertEquals(100_000L, engine.item?.startMs)
    }

    @Test
    fun theKeyOfPlayAndPausePausesWhatPlaysAndPlaysWhatIsPaused() = runTest {
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        playback.toggle()
        runCurrent()
        assertEquals(PlaybackState.Paused, engine.state.value)
        assertEquals(MovieScreenState.PAUSED, playback.state.value)
        playback.toggle()
        runCurrent()
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun theEndOfTheMovieEndsTheScreen() = runTest {
        engine.durationMs = 600_000
        val playback = MoviePlayback(engine, source(), movie, startMs = 590_000, testTimeSource)
        start(playback)
        engine.durationMs = 600_000
        watch(5.seconds)
        engine.positionMs = 600_000
        engine.end()
        runCurrent()

        assertEquals(MovieScreenState.ENDED, playback.state.value)
        assertNull("a movie seen to its end holds no resume", stored)
    }
}
