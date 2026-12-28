package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.SwitchingEngine
import io.github.zimbrel.qorvel.tv.player.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

/** A movie as the screen plays it, from its opening to its close, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class MovieSessionTest {
    private val movie = MovieTitle("source", MovieEntry("2001", "Fictive Film", null, "mkv"))
    private val engine = FakePlaybackEngine<Any>()
    private val events = mutableListOf<String>()
    private var elsewhere: MovieResume? = null
    private var stored: MovieResume? = null
    private val source = MoviePlayerSource(
        itemOf = { _, from -> events += "address from $from"; PlaybackItem("http://stream.invalid/1", isRecording = true, startMs = from) },
        keep = { _, position, _ -> events += "keep $position" },
        seen = { events += "seen" },
        resumeOf = { stored },
        elsewhere = { elsewhere },
        answered = { elsewhere = null },
    )

    private fun TestScope.session(startMs: Long = 0) = MovieSession(backgroundScope, engine, source, movie, startMs, time = testTimeSource).also {
        it.start()
        runCurrent()
        engine.durationMs = 7_200_000
        engine.isSeekable = true
    }

    private fun TestScope.watch(seconds: Int) = repeat(seconds) {
        engine.positionMs += 1_000
        advanceTimeBy(1.seconds)
        runCurrent()
    }

    @Test
    fun closedItStopsAtOnceAndTellsWhereItWas() = runTest {
        val session = session(startMs = 60_000)
        assertEquals(LivePlayback.Playing, session.playback.value)
        watch(40)
        session.close()
        assertEquals(PlaybackState.Idle, engine.state.value, "at once")
        engine.release()
        runCurrent()
        assertEquals("keep 100000", events.last())
        assertEquals(100_000L, session.leftAt)
        session.start()
        session.toggle()
        runCurrent()
        assertEquals(1, engine.preparations, "nothing runs any more")
    }

    @Test
    fun whatAnotherDeviceMayBePlayingOpensOnceTheViewerPlaysIt() = runTest {
        elsewhere = MovieResume(60_000, null, 5, "Bedroom")
        val session = session()
        assertEquals(MovieScreenState.ELSEWHERE to LivePlayback.Held, session.state.value to session.playback.value)
        // Neither a refresh of its source nor the key that only plays, which a headset may send by itself.
        session.restart()
        session.play(true)
        runCurrent()
        assertEquals(emptyList<String>() to 0, events to engine.preparations)
        session.toggle()
        runCurrent()
        assertEquals(MovieScreenState.PLAYING to 1, session.state.value to engine.preparations)
    }

    @Test
    fun whatTheAppLeftWithItsQuestionDoesNotComeBackByItself() = runTest {
        val holder = MovieHolder(backgroundScope, { FakePlaybackEngine<Any>() }, { source }, { awaitCancellation() }, {})
        for (other in listOf(MovieResume(60_000, null, 5, "Bedroom"), null)) {
            elsewhere = other
            holder.open(movie, 0)
            runCurrent()
            holder.release()
            elsewhere = null
            assertEquals(other == null, holder.isLeft)
            holder.resume()
            runCurrent()
            assertEquals(other == null, holder.session != null)
            assertEquals(if (other == null) 2 else 0, events.count { it.startsWith("address") })
        }
        holder.close()
    }

    @Test
    fun itOpensAgainWhereItFailed() = runTest {
        val session = session()
        watch(40)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(MovieScreenState.FAILED, session.state.value)
        assertEquals(LivePlayback.Held, session.playback.value, "nobody watches it")
        session.retry()
        runCurrent()
        assertEquals(2, engine.preparations)
        assertEquals(MovieScreenState.PLAYING, session.state.value)
        assertTrue(events.last().startsWith("address from"))
    }

    /** Whatever it says, it is the same for what counts the time nobody touches the screen. */
    @Test
    fun itsWaitsAreAllALoading() = runTest {
        val session = session()
        engine.buffer()
        runCurrent()
        assertEquals(MovieScreenState.WAITING to LivePlayback.Loading, session.state.value to session.playback.value)
        engine.play()
        engine.hold()
        runCurrent()
        assertEquals(MovieScreenState.HELD to LivePlayback.Loading, session.state.value to session.playback.value)
        engine.fail(PlaybackError.NETWORK)
        engine.loading = true
        runCurrent()
        session.retry()
        runCurrent()
        assertEquals(MovieScreenState.RECONNECTING to LivePlayback.Loading, session.state.value to session.playback.value)
    }

    /** Closed by something else than the viewer: it goes on by itself, but one that is paused stays so until it is played. */
    @Test
    fun startedAgainItGoesOnFromWhereItWasAndPausedItWaits() = runTest {
        val session = session(startMs = 60_000)
        watch(10)
        session.restart()
        assertEquals(PlaybackState.Idle, engine.state.value, "closed at once")
        runCurrent()
        assertEquals("address from 70000", events.last())
        assertEquals(MovieScreenState.PLAYING, session.state.value)

        session.toggle()
        runCurrent()
        session.restart()
        runCurrent()
        assertEquals(PlaybackState.Idle, engine.state.value)
        assertEquals(MovieScreenState.PAUSED, session.state.value)
        session.play(false)
        runCurrent()
        assertEquals(2, engine.preparations)
        assertEquals(70_000L, session.leftAt)
        session.toggle()
        runCurrent()
        assertEquals(3, engine.preparations)
        assertEquals("address from 70000", events.last())
        assertEquals(PlaybackState.Playing, engine.state.value)
        session.toggle()
        assertEquals(PlaybackState.Paused, engine.state.value, "the pause is its own again")
    }

    @Test
    fun whereItIsIsWrittenBeforeTheAppMayGo() = runTest {
        val session = session()
        watch(45)
        session.keep()
        runCurrent()
        assertEquals("keep 45000", events.last())
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    private fun sound(id: String, language: String) = PlaybackTrack(id, TrackKind.AUDIO, language, null)
    private fun text(id: String, language: String) = PlaybackTrack(id, TrackKind.SUBTITLE, language, null)
    private val offered = listOf(sound("1", "fr"), sound("2", "en"), text("3", "nl"))

    @Test
    fun theTracksChosenHoldThroughAFailureAndTheMovieKeepsItsPlace() = runTest {
        val session = session(startMs = 60_000)
        engine.setPreferredLanguages(listOf("fr"), listOf("nl"))
        engine.offerTracks(offered)
        watch(10)
        session.tracks.run { choose(offered[1]); turnSubtitlesOff() }
        runCurrent()
        assertEquals(mapOf(TrackKind.AUDIO to offered[1]), session.playingTracks.value)
        assertEquals(1 to 70_000L, engine.preparations to engine.positionMs, "it goes on where it is")
        assertEquals(PlaybackState.Playing, engine.state.value)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        session.retry()
        runCurrent()
        engine.offerTracks(offered)
        assertEquals(mapOf(TrackKind.AUDIO to offered[1]), session.playingTracks.value)
    }

    /** The other engine numbers the tracks its own way: those of the language chosen are found again. */
    @Test
    fun theTracksChosenGoFromAnEngineToTheOther() = runTest {
        val first = FakePlaybackEngine<Any>()
        val second = FakePlaybackEngine<Any>()
        var reads = EngineChoice.MEDIA3
        val both = SwitchingEngine(first) { second }.apply { setPreferredLanguages(listOf("fr"), listOf("nl")) }
        val source = MoviePlayerSource({ _, from -> PlaybackItem("http://stream.invalid/1", startMs = from, engine = reads) }, { _, _, _ -> }, {}, { null })
        val session = MovieSession(backgroundScope, both, source, movie, 60_000, time = testTimeSource).also { it.start() }
        runCurrent()
        first.offerTracks(offered)
        session.tracks.run { choose(offered[1]); turnSubtitlesOff() }
        reads = EngineChoice.LIBVLC
        session.restart()
        runCurrent()
        assertEquals(60_000L, second.item?.startMs)
        val others = listOf(sound("a", "fr"), sound("b", "en"), text("c", "nl"))
        second.offerTracks(others)
        runCurrent()
        assertEquals(mapOf(TrackKind.AUDIO to others[1]), session.playingTracks.value)
    }

    @Test
    fun theWholeWindowComesWithItsControls() = runTest {
        val session = session()
        session.showControls(false)
        session.showWhole(true)
        assertTrue(session.fullscreen.value && session.controls.value)
        session.showWhole(false)
        assertFalse(session.fullscreen.value)
    }

    /** The app comes back in front, on a new engine: another device went on with the movie meanwhile, or it did not. */
    @Test
    fun backInTheAppItGoesOnFromWhereAnotherDeviceStoppedItSinceAndOnlyThen() = runTest {
        for ((sinceMs, from) in listOf(null to 610_000L, 1_500_000L to 1_500_000L)) {
            stored = MovieResume(600_000, 7_200_000, 5, "Bedroom")
            val holder = MovieHolder<Any>(backgroundScope, { FakePlaybackEngine() }, { source }, { awaitCancellation() }, {})
            holder.open(movie, 600_000)
            runCurrent()
            // A glance: nothing of it is kept.
            (holder.engine as FakePlaybackEngine).positionMs = 610_000
            advanceTimeBy(2.seconds)
            holder.release()
            runCurrent()
            events.clear()
            if (sinceMs != null) stored = MovieResume(sinceMs, 7_200_000, 50, "Bedroom")
            holder.resume()
            runCurrent()
            assertEquals("address from $from", events.first())
            holder.close()
            runCurrent()
        }
    }
}
