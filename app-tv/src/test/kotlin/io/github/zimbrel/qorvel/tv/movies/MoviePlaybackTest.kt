package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** How a movie opens, plays, is told and ends, with an engine that plays what the test says, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class MoviePlaybackTest {

    private val movie = MovieEntry("2001", "Fictive Film", "21", "mkv")
    private val engine = FakePlaybackEngine<Any>()
    private val events = mutableListOf<String>()
    private var stored: MovieResume? = null
    private var announced: Long? = null
    private var elsewhere: MovieResume? = null
    private var answeredAt: Long? = null
    private var endedAt: Long? = null

    /** Where another device had stopped it, each time it was opened without going on from there. */
    private val left = mutableListOf<Long?>()
    private var untilHeard: (suspend () -> Unit)? = null
    private lateinit var job: Job

    private fun source(itemOf: suspend (MovieEntry, Long) -> PlaybackItem = { m, from ->
        events += "address ${m.key} from $from"
        PlaybackItem("http://stream.invalid/${m.key}", isRecording = true, startMs = from)
    }) = MoviePlayerSource(
        engine = { error("the engine is given") },
        itemOf = itemOf,
        keep = { m, position, duration ->
            events += "keep ${m.key} $position"
            stored = MovieResume(position, duration, 0)
        },
        resumeOf = { stored },
        trackLanguages = emptyFlow(),
        seen = { m ->
            events += "seen ${m.key}"
            stored = null
            endedAt = 60
        },
        announcedOf = { announced },
        elsewhere = { elsewhere?.takeIf { it.updatedAt != answeredAt } },
        answered = { answeredAt = elsewhere?.updatedAt },
        endedAt = { endedAt },
        opened = { _, late -> left += late?.positionMs },
        untilHeard = untilHeard,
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

    /** Opened once: a movie some of which was seen waits, or is opened again, and does not say that it opens. */
    @Test
    fun aMovieThatWasSeenWaitsOrIsOpenedAgainAndOpensNoMore() = runTest {
        engine.loading = true
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        assertEquals(MovieScreenState.OPENING, playback.state.value)
        engine.loading = false
        engine.play()
        runCurrent()
        assertEquals(MovieScreenState.PLAYING, playback.state.value)

        engine.buffer()
        runCurrent()
        assertEquals(MovieScreenState.WAITING, playback.state.value)
        engine.play()
        runCurrent()
        assertEquals(MovieScreenState.PLAYING, playback.state.value)

        for (stops in listOf<() -> Unit>({ engine.fail(PlaybackError.NETWORK) }, { engine.stop() })) {
            stops()
            runCurrent()
            job.cancel()
            runCurrent()
            engine.loading = true
            start(playback)
            assertEquals(MovieScreenState.RECONNECTING, playback.state.value)
            engine.loading = false
            engine.play()
            runCurrent()
            assertEquals(MovieScreenState.PLAYING, playback.state.value)
        }
    }

    /** Another app has the sound for a moment: nothing loads. */
    @Test
    fun aMovieThatIsHeldNeitherOpensNorLoads() = runTest {
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        engine.hold()
        runCurrent()
        assertEquals(MovieScreenState.HELD, playback.state.value)
        engine.buffer()
        runCurrent()
        assertEquals(MovieScreenState.WAITING, playback.state.value)
        engine.play()
        engine.hold()
        runCurrent()
        engine.regain()
        runCurrent()
        assertEquals(MovieScreenState.PLAYING, playback.state.value)
    }

    /** Neither the time that goes by nor the app that comes back opens it, though the other device may have stopped by then. */
    @Test
    fun aMovieThatAnotherDeviceMayBePlayingIsNotOpenedUntilTheViewerSaysSo() = runTest {
        elsewhere = MovieResume(1_200_000, 7_200_000, 5, "Bedroom")
        stored = elsewhere
        val playback = MoviePlayback(engine, source(), movie, startMs = 900_000, testTimeSource)
        start(playback)
        assertEquals(MovieScreenState.ELSEWHERE to "Bedroom", playback.state.value to playback.otherDevice)
        advanceTimeBy(120.seconds)
        elsewhere = null
        job.cancel()
        runCurrent()
        start(playback)
        assertEquals(MovieScreenState.ELSEWHERE, playback.state.value)
        assertEquals(emptyList<String>() to 0, events to engine.preparations)

        job.cancel()
        runCurrent()
        // It went on there meanwhile.
        stored = MovieResume(1_500_000, 7_200_000, 6, "Bedroom")
        playback.playAnyway()
        start(playback)
        assertEquals(listOf("address 2001 from 1500000"), events)
        assertEquals(MovieScreenState.PLAYING, playback.state.value)
    }

    /** Back in the app, what the other device did meanwhile is not here yet: it is awaited, which is no opening, then the movie goes on from there. */
    @Test
    fun aMovieThatWentOnElsewhereMeanwhileGoesOnFromThereOnceItIsHeard() = runTest {
        var isLate = false
        untilHeard = {
            if (isLate) {
                delay(2.seconds)
                stored = MovieResume(3_000_000, 7_200_000, 9, "Bedroom")
            }
        }
        stored = MovieResume(900_000, 7_200_000, 1)
        val playback = MoviePlayback(engine, source(), movie, startMs = 900_000, testTimeSource)
        assertEquals(MovieScreenState.HEARING, playback.state.value)
        start(playback)
        watch(40.seconds)
        job.cancel()
        engine.stop()
        runCurrent()
        events.clear()
        isLate = true
        start(playback)
        assertEquals(MovieScreenState.HEARING, playback.state.value)
        assertEquals(1, engine.preparations)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals("address 2001 from 3000000", events.first())
        assertEquals(MovieScreenState.PLAYING, playback.state.value)
    }

    /** Hardly begun again from its start, a movie is not where another device had left it before. */
    @Test
    fun aMovieHardlyBegunAgainStaysThereUnlessItWentOnElsewhereSince() = runTest {
        stored = MovieResume(2_700_000, 7_200_000, 5, "Bedroom")
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        watch(10.seconds)
        fun again(): String {
            job.cancel()
            runCurrent()
            start(playback)
            return events.last { it.startsWith("address") }
        }
        assertEquals("address 2001 from 10000", again())
        stored = MovieResume(3_000_000, 7_200_000, 9, "Bedroom")
        assertEquals("address 2001 from 3000000", again())
    }

    @Test
    fun aMovieAskedFromItsStartStartsThereAfterTheNotice() = runTest {
        elsewhere = MovieResume(1_200_000, 7_200_000, 5, "Bedroom")
        stored = elsewhere
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        playback.playAnyway()
        job.cancel()
        runCurrent()
        start(playback)
        assertEquals(listOf("address 2001 from 0"), events)
    }

    /** What the viewer answered holds until that device tells again that it plays. */
    @Test
    fun aMovieIsAskedAboutAgainOnlyOnceTheOtherDeviceWentOnWithIt() = runTest {
        elsewhere = MovieResume(1_200_000, 7_200_000, 5, "Bedroom")
        val playback = MoviePlayback(engine, source(), movie, startMs = 1_200_000, testTimeSource)
        start(playback)
        playback.playAnyway()
        fun again() {
            job.cancel()
            runCurrent()
            start(playback)
        }
        again()
        again()
        assertEquals(MovieScreenState.PLAYING, playback.state.value)
        elsewhere = MovieResume(1_230_000, 7_200_000, 35, "Bedroom")
        again()
        assertEquals(MovieScreenState.ELSEWHERE, playback.state.value)
        assertEquals("nothing more was asked", 2, engine.preparations)
    }

    @Test
    fun aMovieThatFailedBeforeAnyOfItWasSeenOpensAgain() = runTest {
        engine.loading = true
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        job.cancel()
        runCurrent()
        start(playback)
        assertEquals(MovieScreenState.OPENING, playback.state.value)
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
    fun aMovieThatReachesItsEndIsToldAsSeen() = runTest {
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        engine.durationMs = 100_000
        watch(96.seconds)
        assertEquals("seen 2001", events.last())
        assertEquals(1, events.count { it.startsWith("seen") })
    }

    @Test
    fun aNoticeFarShorterThanWhatWasToldOfTheMovieLeavesWhereItStopped() = runTest {
        stored = MovieResume(3_600_000, 7_200_000, 0)
        announced = 7_200_000
        start(MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource))
        engine.durationMs = 20_000
        watch(19.seconds)
        engine.end()
        runCurrent()
        job.cancel()
        runCurrent()
        assertEquals(listOf("address 2001 from 0"), events)
        assertEquals(3_600_000L, stored?.positionMs)
    }

    /** Left before thirty seconds of it went by, wherever it opened; its end is told all the same. */
    @Test
    fun aGlanceTellsNothing() = runTest {
        fun open(startMs: Long) = MoviePlayback(engine, source(), movie, startMs, testTimeSource).also { start(it); engine.durationMs = 7_200_000 }
        for (from in listOf(0L, 3_600_000L)) {
            open(from)
            watch(29.seconds)
            engine.pause()
            runCurrent()
            job.cancel()
            runCurrent()
            assertEquals("address 2001 from $from", events.last())
        }
        open(3_600_000)
        watch(30.seconds)
        job.cancel()
        runCurrent()
        assertEquals("keep 2001 3630000", events.last())
        // Going somewhere in it is no glance.
        val playback = open(3_600_000)
        engine.isSeekable = true
        playback.moveTo(5)
        advanceTimeBy(900.milliseconds)
        runCurrent()
        assertEquals("keep 2001 3600000", events.last())
        job.cancel()
        runCurrent()
        open(6_835_000)
        watch(10.seconds)
        assertEquals("seen 2001", events.last())
    }

    /** The one that runs is stopped, as the app goes behind. */
    private fun TestScope.goBehind() {
        job.cancel()
        runCurrent()
        engine.stop()
        events.clear()
    }

    /** Nothing is kept of a glance: what was kept long before is not where the viewer is. */
    @Test
    fun aGlanceGoesOnFromWhereItIsOnceTheAppIsBack() = runTest {
        for ((startMs, seconds) in listOf(0L to 10, 1_200_000L to 25)) {
            stored = MovieResume(1_200_000, 7_200_000, 0)
            val playback = MoviePlayback(engine, source(), movie, startMs, testTimeSource)
            start(playback)
            engine.durationMs = 7_200_000
            watch(seconds.seconds)
            goBehind()
            assertEquals(1_200_000L, stored?.positionMs)
            start(playback)
            assertEquals(listOf("address 2001 from ${startMs + seconds * 1_000}"), events)
            goBehind()
        }
    }

    /** The same after a failure, that the viewer asks again after. */
    @Test
    fun aGlanceThatFailsGoesOnFromWhereItWas() = runTest {
        stored = MovieResume(1_200_000, 7_200_000, 0)
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        engine.durationMs = 7_200_000
        watch(10.seconds)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        job.cancel()
        runCurrent()
        start(playback)
        assertEquals("address 2001 from 10000", events.last())
    }

    @Test
    fun severalGlancesOfOneOpeningAddUp() = runTest {
        stored = MovieResume(1_200_000, 7_200_000, 0)
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        repeat(2) {
            start(playback)
            engine.durationMs = 7_200_000
            watch(14.seconds)
            goBehind()
            assertEquals(1_200_000L, stored?.positionMs)
        }
        start(playback)
        engine.durationMs = 7_200_000
        watch(4.seconds)
        goBehind()
        assertEquals(32_000L, stored?.positionMs)
        // Watched now, it is told however short what follows is.
        start(playback)
        engine.durationMs = 7_200_000
        watch(3.seconds)
        goBehind()
        assertEquals(35_000L, stored?.positionMs)
    }

    /** Where a notice was is nowhere in what it stood for. */
    @Test
    fun afterANoticeItGoesOnFromWhereItWasBefore() = runTest {
        announced = 7_200_000
        stored = MovieResume(1_200_000, 7_200_000, 0)
        val playback = MoviePlayback(engine, source(), movie, startMs = 1_200_000, testTimeSource)
        start(playback)
        // Its length is known only after a while.
        watch(2.seconds)
        engine.positionMs = 2_000
        engine.durationMs = 20_000
        watch(10.seconds)
        goBehind()
        assertEquals(1_200_000L, stored?.positionMs)
        start(playback)
        assertEquals(listOf("address 2001 from 1200000"), events)
        // The movie itself, then the notice again.
        engine.durationMs = 7_200_000
        watch(60.seconds)
        goBehind()
        start(playback)
        engine.positionMs = 0
        engine.durationMs = 20_000
        watch(10.seconds)
        goBehind()
        start(playback)
        assertEquals(listOf("address 2001 from 1260000"), events)
    }

    @Test
    fun aMovieWhoseEngineIsStuckSaysSo() = runTest {
        val playback = MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource)
        start(playback)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(MovieScreenState.FAILED, playback.state.value)
        assertEquals("a network failure is tried again", null, playback.stuck)
        engine.fail(PlaybackError.STUCK)
        runCurrent()
        assertEquals(MoviePlayback.Stuck.CHANGE_OR_QUIT, playback.stuck)
        engine.fail(PlaybackError.STUCK_FOR_GOOD)
        runCurrent()
        assertEquals(MoviePlayback.Stuck.QUIT, playback.stuck)
    }

    /** The engine of the try before is still stuck: the address that was not given is the failure, and a network one is not the engine's. */
    @Test
    fun aMovieThatFailsToGiveItsAddressDoesNotBlameTheStuckEngine() = runTest {
        engine.fail(PlaybackError.STUCK)
        val playback = MoviePlayback(engine, source { _, _ -> throw java.io.IOException("no address") }, movie, startMs = 0, testTimeSource)
        start(playback)
        assertEquals(MovieScreenState.FAILED, playback.state.value)
        assertEquals(null, playback.stuck)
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

    /** Opened by a server that gives parts, [lengthMs] long. */
    private fun TestScope.movable(startMs: Long = 0, lengthMs: Long = 7_200_000): MoviePlayback {
        val playback = MoviePlayback(engine, source(), movie, startMs, testTimeSource)
        start(playback)
        engine.durationMs = lengthMs
        engine.isSeekable = true
        advance(500.milliseconds)
        events.clear()
        return playback
    }

    private fun TestScope.advance(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    @Test
    fun theProgressIsReadAsItPlays() = runTest {
        val playback = MoviePlayback(engine, source(), movie, startMs = 90_000, testTimeSource)
        assertEquals("before anything is opened", MovieProgress(90_000), playback.progress.value)
        start(playback)
        assertEquals(MovieProgress(90_000), playback.progress.value)
        engine.durationMs = 7_200_000
        engine.isSeekable = true
        watch(2.seconds)
        assertEquals(MovieProgress(92_000, 7_200_000, canMove = true), playback.progress.value)
    }

    @Test
    fun aPressAimsAtOnceAndTheMovieGoesThereOnceThePressesStop() = runTest {
        val playback = movable(startMs = 600_000)
        playback.move(forward = true)
        assertEquals(MovieProgress(610_000, 7_200_000, canMove = true, aimsForward = true), playback.progress.value)
        advance(700.milliseconds)
        playback.move(forward = true)
        assertEquals(620_000L, playback.progress.value.positionMs)
        advance(700.milliseconds)
        assertEquals("nothing is asked while the keys go on", emptyList<Long>(), engine.seeks)
        advance(200.milliseconds)
        assertEquals(listOf(620_000L), engine.seeks)
        assertEquals(MovieProgress(620_000, 7_200_000, canMove = true), playback.progress.value)
        assertEquals("the same opening", 1, engine.preparations)
    }

    @Test
    fun theStepsGrowOneWayAndStartAgainTheOther() = runTest {
        val playback = movable(startMs = 3_600_000)
        fun step(forward: Boolean) = playback.progress.value.positionMs.let { before ->
            playback.move(forward)
            (playback.progress.value.positionMs - before) / 1_000
        }
        assertEquals(List(4) { 10L } + List(4) { 30L } + List(6) { 60L } + 120L, List(15) { step(forward = true) })
        assertEquals(-10L, step(forward = false))
        advance(1.seconds)
        assertEquals("once there, they start again", -10L, step(forward = false))
        assertEquals(1, engine.seeks.size)
    }

    /** A key held repeats every fifty milliseconds. */
    @Test
    fun theButtonsGoTenSecondsAtATimeAndAskOnce() = runTest {
        val playback = movable(startMs = 600_000)
        repeat(9) { playback.skip(forward = true) }
        assertEquals(690_000L, playback.progress.value.positionMs)
        playback.skip(forward = false)
        assertEquals(680_000L, playback.progress.value.positionMs)
        assertEquals("nothing is asked yet", emptyList<Long>(), engine.seeks)
        advance(1.seconds)
        assertEquals(listOf(680_000L), engine.seeks)
    }

    @Test
    fun aHeldKeyGoesAtAPaceThatCanBeReadAndAsksOnce() = runTest {
        val playback = movable()
        playback.move(forward = true)
        repeat(40) {
            advance(50.milliseconds)
            playback.move(forward = true, isHeld = true)
        }
        assertEquals("eight steps after the first in two seconds", 220_000L, playback.progress.value.positionMs)
        assertEquals(emptyList<Long>(), engine.seeks)
        advance(1.seconds)
        assertEquals(listOf(220_000L), engine.seeks)
    }

    @Test
    fun aMoveStopsShortOfTheEndAndAtTheStart() = runTest {
        val playback = movable(startMs = 595_000 - 15_000, lengthMs = 600_000)
        repeat(3) { playback.move(forward = true) }
        assertEquals(590_000L, playback.progress.value.positionMs)
        advance(1.seconds)
        playback.move(forward = true)
        advance(1.seconds)
        assertEquals("there already, nothing more is asked", listOf(590_000L), engine.seeks)
        playback.moveTo(0)
        playback.move(forward = false)
        assertEquals(0L, playback.progress.value.positionMs)
    }

    @Test
    fun aDigitGoesToItsTenth() = runTest {
        val playback = movable()
        playback.moveTo(7)
        assertEquals(MovieProgress(5_040_000, 7_200_000, canMove = true, aimsForward = true), playback.progress.value)
        advance(1.seconds)
        assertEquals(listOf(5_040_000L), engine.seeks)
        playback.moveTo(2)
        assertEquals("the way it goes from where the movie is", false, playback.progress.value.aimsForward)
    }

    @Test
    fun aMovieThatCannotBeMovedInSaysSoAndIsAskedNothing() = runTest {
        val playback = movable()
        for (seekable in listOf(null, false)) {
            engine.isSeekable = seekable
            playback.move(forward = true)
            playback.moveTo(5)
            advance(1.seconds)
            assertEquals(MovieProgress(0, 7_200_000, canMove = seekable), playback.progress.value)
        }
        assertEquals(emptyList<Long>(), engine.seeks)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun aMovePausedKeepsThePause() = runTest {
        val playback = movable()
        playback.toggle()
        playback.move(forward = true)
        advance(1.seconds)
        assertEquals(listOf(10_000L), engine.seeks)
        assertEquals(PlaybackState.Paused, engine.state.value)
    }

    /** Left while it waits for the stream from there, the movie is resumed from there. */
    @Test
    fun whereTheViewerWentIsKeptAtOnce() = runTest {
        val playback = movable()
        playback.moveTo(5)
        advance(900.milliseconds)
        assertEquals("keep 2001 3600000", events.last())
        engine.buffer()
        runCurrent()
        job.cancel()
        runCurrent()
        engine.stop()
        assertEquals(3_600_000L, stored?.positionMs)
        start(playback)
        assertEquals(3_600_000L, engine.item?.startMs)
    }

    /** Too near its start for a resume to be kept, it goes on from where it was all the same. */
    @Test
    fun askedAgainAfterAFailureItGoesOnFromWhereItWas() = runTest {
        val playback = movable()
        watch(20.seconds)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(MovieScreenState.FAILED, playback.state.value)
        playback.move(forward = true)
        advance(1.seconds)
        assertEquals(emptyList<Long>(), engine.seeks)
        job.cancel()
        runCurrent()
        start(playback)
        assertEquals(20_000L, engine.item?.startMs)
        assertEquals(MovieScreenState.PLAYING, playback.state.value)
    }

    @Test
    fun theKeysThatOnlyPlayOrOnlyPauseDoThatAlone() = runTest {
        val playback = movable()
        playback.play(true)
        assertEquals(PlaybackState.Playing, engine.state.value)
        repeat(2) { playback.play(false) }
        assertEquals(PlaybackState.Paused, engine.state.value)
        playback.play(true)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    /** Stopped at 1 h 20, then opened from its start. */
    private fun TestScope.fromTheStart(): MoviePlayback {
        stored = MovieResume(FAR_MS, 7_200_000, 0)
        return movable()
    }

    @Test
    fun aGlanceFromTheStartLeavesWhereItStopped() = runTest {
        fromTheStart()
        watch(10.seconds)
        engine.pause()
        runCurrent()
        goBehind()
        assertEquals(FAR_MS, stored?.positionMs)
    }

    /** What it kept further on is still the last place worth coming back to. */
    @Test
    fun goingBackToTheStartForgetsNothing() = runTest {
        stored = MovieResume(FAR_MS, 7_200_000, 0)
        val resumed = movable(startMs = FAR_MS)
        resumed.moveTo(0)
        watch(10.seconds)
        goBehind()
        assertEquals(FAR_MS, stored?.positionMs)

        val fromTheStart = fromTheStart()
        fromTheStart.moveTo(5)
        advance(1.seconds)
        fromTheStart.moveTo(0)
        watch(10.seconds)
        goBehind()
        assertEquals("where the viewer went", 3_600_000L, stored?.positionMs)
    }

    /** The viewer is there, whatever is kept further on. */
    @Test
    fun oneThatWentBackToItsStartGoesOnFromThereOnceTheAppIsBack() = runTest {
        val playback = movable(startMs = FAR_MS)
        watch(40.seconds)
        playback.moveTo(0)
        advance(1.seconds)
        watch(10.seconds)
        goBehind()
        start(playback)
        assertEquals(listOf("address 2001 from 10000"), events)
        engine.durationMs = 7_200_000
        watch(25.seconds)
        goBehind()
        assertEquals("watched from there now", 35_000L, stored?.positionMs)
        start(playback)
        assertEquals(listOf("address 2001 from 35000"), events)
    }

    @Test
    fun watchedFromTheStartItIsKeptThereInPlaceOfWhereItStopped() = runTest {
        fromTheStart()
        watch(31.seconds)
        goBehind()
        assertEquals(31_000L, stored?.positionMs)
    }

    private companion object {
        const val FAR_MS = 4_800_000L
    }

    /** Nothing was known of it as the viewer chose it: what is known once it opens counts. Asked for from its start, it starts there. */
    @Test
    fun aMovieNothingWasKnownOfOpensWhereAnotherDeviceIsHeardToHaveStoppedIt() = runTest {
        for ((startMs, from) in listOf(null to 1_200_000L, 0L to 0L)) {
            stored = MovieResume(1_200_000, 7_200_000, 5, "Bedroom")
            events.clear()
            start(MoviePlayback(engine, source(), movie, startMs, testTimeSource))
            assertEquals(listOf("address 2001 from $from"), events)
            goBehind()
        }
    }

    /** Going on would have it begun again. */
    @Test
    fun aMovieEndedOnAnotherDeviceMeanwhileEndsHereWithoutAStream() = runTest {
        stored = MovieResume(900_000, 7_200_000, 1)
        val playback = MoviePlayback(engine, source(), movie, startMs = 900_000, testTimeSource)
        start(playback)
        engine.durationMs = 7_200_000
        watch(40.seconds)
        goBehind()
        stored = null
        endedAt = 50
        start(playback)
        assertEquals(MovieScreenState.ENDED, playback.state.value)
        assertEquals(emptyList<String>() to 1, events to engine.preparations)
    }

    /** What the viewer ended here a long time ago, or just now, is not another device going on. */
    @Test
    fun aMovieEndedHereOpensAgainWhereItIsAsked() = runTest {
        endedAt = 50
        val playback = MoviePlayback(engine, source(), movie, startMs = 900_000, testTimeSource)
        start(playback)
        assertEquals(listOf("address 2001 from 900000"), events)
        engine.durationMs = 1_000_000
        watch(96.seconds)
        assertEquals("seen 2001", events.last())
        goBehind()
        start(playback)
        assertEquals(1, events.size)
        assertEquals(MovieScreenState.PLAYING, playback.state.value)
    }

    /** Told during the very wait before its first opening. */
    @Test
    fun aMovieHeardToHaveEndedElsewhereAsItIsOpenedDoesNotOpen() = runTest {
        stored = MovieResume(900_000, 7_200_000, 1)
        untilHeard = {
            delay(1.seconds)
            stored = null
            endedAt = 50
        }
        val playback = MoviePlayback(engine, source(), movie, startMs = 900_000, testTimeSource)
        start(playback)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(MovieScreenState.ENDED, playback.state.value)
        assertEquals(emptyList<String>() to 0, events to engine.preparations)
    }

    /** The other device ended it while this one asked whether to play it all the same. */
    @Test
    fun aMovieEndedElsewhereDuringTheQuestionDoesNotOpen() = runTest {
        elsewhere = MovieResume(1_200_000, 7_200_000, 5, "Bedroom")
        stored = elsewhere
        val playback = MoviePlayback(engine, source(), movie, startMs = 1_200_000, testTimeSource)
        start(playback)
        assertEquals(MovieScreenState.ELSEWHERE, playback.state.value)
        stored = null
        endedAt = 50
        playback.playAnyway()
        job.cancel()
        runCurrent()
        start(playback)
        assertEquals(MovieScreenState.ENDED, playback.state.value)
        assertEquals(emptyList<String>() to 0, events to engine.preparations)
    }

    /** Asked for from its start, it starts there: the place of another device heard of since is said to be left behind, not that which showed as it was asked for. */
    @Test
    fun aPlaceHeardOfOnceTheStartWasAskedForIsSaidToBeLeft() = runTest {
        stored = MovieResume(1_200_000, 7_200_000, 5, "Bedroom")
        start(MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource))
        assertEquals(listOf<Long?>(null), left)
        job.cancel()
        runCurrent()
        untilHeard = {
            delay(1.seconds)
            stored = MovieResume(1_500_000, 7_200_000, 9, "Bedroom")
        }
        start(MoviePlayback(engine, source(), movie, startMs = 0, testTimeSource))
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(listOf(null, 1_500_000L), left)
        assertEquals("address 2001 from 0", events.last { it.startsWith("address") })
    }
}
