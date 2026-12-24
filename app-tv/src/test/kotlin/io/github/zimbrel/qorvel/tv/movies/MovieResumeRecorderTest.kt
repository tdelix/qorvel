package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What is kept of where a movie stopped, in virtual time, with an engine that plays what the test says. */
@OptIn(ExperimentalCoroutinesApi::class)
class MovieResumeRecorderTest {

    private val engine = FakePlaybackEngine<Any>()
    private val movie = MutableStateFlow<String?>(null)
    private val told = mutableListOf<String>()
    private lateinit var job: Job
    private lateinit var recorder: MovieResumeRecorder<String>

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        recorder = MovieResumeRecorder(
            engine, movie, testTimeSource,
            write = { m, position, duration -> told += "write $m $position $duration" },
            clear = { m -> told += "clear $m" },
            seen = { m -> told += "seen $m" },
        )
        job = backgroundScope.launch { recorder.run() }
        runCurrent()
        body()
    }

    /** The screen prepares an item, then says which movie it is. */
    private fun open(key: String, startMs: Long = 0) {
        engine.prepare(PlaybackItem("http://stream.invalid/$key", startMs = startMs))
        engine.durationMs = DURATION
        movie.value = key
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    /** The movie plays one second more each second, from where it is. */
    private fun TestScope.watch(time: Duration) {
        repeat(time.inWholeSeconds.toInt()) {
            engine.positionMs += 1_000
            pass(1.seconds)
        }
    }

    private fun TestScope.start(key: String, at: Long = 0) {
        open(key, at)
        runCurrent()
        engine.play()
        runCurrent()
    }

    @Test
    fun whilePlayingItWritesEveryThirtySecondsOnlyWhereThePositionMoved() = test {
        start("a")
        watch(29.seconds)
        assertEquals(emptyList<String>(), told)
        watch(1.seconds)
        assertEquals(listOf("write a 30000 $DURATION"), told)
        watch(30.seconds)
        assertEquals(2, told.size)
    }

    @Test
    fun anEngineThatStaysWhereItIsWritesNothing() = test {
        start("a", at = 600_000)
        pass(5.seconds)
        pass(120.seconds)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun aPauseWritesTheMomentAndAResumeWaitsThirtySecondsMore() = test {
        start("a")
        watch(45.seconds)
        told.clear()
        engine.pause()
        runCurrent()
        assertEquals(listOf("write a 45000 $DURATION"), told)
        told.clear()
        engine.play()
        runCurrent()
        watch(29.seconds)
        assertEquals(emptyList<String>(), told)
        watch(1.seconds)
        assertEquals(listOf("write a 75000 $DURATION"), told)
    }

    @Test
    fun aStopWritesTheLastPositionReadNotZero() = test {
        start("a")
        watch(100.seconds)
        told.clear()
        engine.stop()
        runCurrent()
        assertEquals(0L, engine.positionMs)
        assertEquals(listOf("write a 100000 $DURATION"), told)
        job.cancel()
        runCurrent()
        assertEquals("told once", 1, told.size)
    }

    @Test
    fun theScreenThatGoesWritesTheLastPositionOnceAndNothingMoreHappens() = test {
        start("a")
        watch(100.seconds)
        told.clear()
        job.cancel()
        runCurrent()
        assertEquals(listOf("write a 100000 $DURATION"), told)
        told.clear()
        engine.positionMs += 100_000
        pass(10.seconds * 60)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun anotherMovieWritesTheOneThatLeavesThenFollowsTheNew() = test {
        start("a")
        watch(70.seconds)
        told.clear()
        // The new item is prepared before the movie is named: the position of the old one is not read for it.
        open("b")
        runCurrent()
        assertEquals(listOf("write a 70000 $DURATION"), told)
        told.clear()
        engine.play()
        runCurrent()
        watch(40.seconds)
        assertEquals(listOf("write b 30000 $DURATION"), told)
    }

    @Test
    fun aMovieThatChangesSettlesTheOneLeftAndNeverWritesItsPositionUnderTheOther() = test {
        start("a")
        watch(35.seconds)
        // The change comes with the tick that is due: the engine already gave up the position of "a".
        open("b")
        pass(1.seconds)
        assertEquals(listOf("write a 30000 $DURATION", "write a 35000 $DURATION"), told)
    }

    @Test
    fun beyond95PercentTheResumeIsClearedOnceAndNotWrittenAgain() = test {
        start("a", at = 6_830_000)
        watch(30.seconds)
        assertEquals(listOf("seen a"), told)
        watch(60.seconds)
        assertEquals(listOf("seen a"), told)
        engine.pause()
        runCurrent()
        assertEquals(listOf("seen a"), told)
    }

    /** Its end is news, though what it kept is gone already. */
    @Test
    fun aMovieHardlyBegunThenMovedToItsEndIsSeen() = test {
        start("a")
        watch(5.seconds)
        engine.pause()
        runCurrent()
        assertEquals(listOf("clear a"), told)
        engine.positionMs = 7_000_000
        engine.play()
        runCurrent()
        watch(10.seconds)
        assertEquals(listOf("clear a", "seen a"), told)
    }

    @Test
    fun anUnknownDurationKeepsItsResumeNeverCleared() = test {
        open("a", 7_000_000)
        engine.durationMs = null
        runCurrent()
        engine.play()
        engine.durationMs = null
        runCurrent()
        watch(30.seconds)
        assertEquals(listOf("write a 7030000 null"), told)
    }

    @Test
    fun underTheFloorNothingIsWrittenAndWhatWasThereIsCleared() = test {
        start("a")
        watch(10.seconds)
        assertEquals(emptyList<String>(), told)
        engine.pause()
        runCurrent()
        assertEquals(listOf("clear a"), told)
    }

    @Test
    fun aWaitAndAFailureTellNothing() = test {
        start("a")
        watch(60.seconds)
        told.clear()
        engine.buffer()
        runCurrent()
        pass(120.seconds)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        pass(120.seconds)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun nothingIsToldBeforeAMovieIsNamedOrWhileNothingPlays() = test {
        pass(300.seconds)
        engine.prepare(PlaybackItem("http://stream.invalid/a"))
        pass(300.seconds)
        movie.value = "a"
        pass(300.seconds)
        assertEquals(emptyList<String>(), told)
        job.cancel()
        runCurrent()
        assertEquals(emptyList<String>(), told)
    }

    /** The stream may never come from there: the place is kept without waiting for it, and once. */
    @Test
    fun aMoveIsToldAtOnceAndNotAgainAsTheMovieIsLeft() = test {
        open("a")
        engine.play()
        watch(5.seconds)
        recorder.moved(3_000_000)
        engine.buffer()
        runCurrent()
        assertEquals(listOf("write a 3000000 $DURATION"), told)
        job.cancel()
        runCurrent()
        assertEquals(1, told.size)
    }

    @Test
    fun aMoveBackToTheStartForgets() = test {
        open("a")
        engine.play()
        watch(5.seconds)
        recorder.moved(0)
        assertEquals(listOf("clear a"), told)
    }

    private companion object {
        const val DURATION = 7_200_000L
    }
}
