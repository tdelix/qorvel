package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * A late list, refreshed as the apps do: it gives way to what plays, is put off, and what its sources renamed is looked for in the same run. Each step
 * takes its time, a virtual one, and what plays ends within each of them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RefreshAfterPlaybackTest {
    private val test = TestScope()
    private val clock = object : Clock {
        override fun now(): Instant = START + test.testScheduler.currentTime.milliseconds
    }
    private val isStreamOpen = MutableStateFlow(false)
    private val priority = PlaybackPriority(closed = { isStreamOpen.first { !it } })
    private var refreshedAt = START - 25.hours

    /** When the provider was asked, and whether a stream was open then. */
    private val asked = mutableListOf<Pair<Instant, Boolean>>()
    private var underWay = 0
    private var mostAtOnce = 0

    /** Reading the plans takes a while, as from the database. */
    private val plans = flow {
        delay(READING)
        emit(listOf(RefreshPlan(ID, 24.hours.inWholeMilliseconds, refreshedAt.toEpochMilliseconds(), createdAt = null)))
    }
    private val tasks = ForegroundRefreshTasks(test.backgroundScope, MutableStateFlow(true), clock) { refresh() }
    private val schedule = RefreshSchedule(plans, tasks, clock)

    private suspend fun refresh(): RefreshEnd {
        val ran = priority.unlessPlaying {
            asked += clock.now() to isStreamOpen.value
            mostAtOnce = maxOf(mostAtOnce, ++underWay)
            try {
                delay(DOWNLOAD)
                refreshedAt = clock.now()
            } finally {
                underWay--
            }
        }
        if (!ran) {
            delay(GIVING_WAY)
            schedule.postpone(ID)
        }
        priority.unlessPlaying(asksNothing = true) { delay(RENAMES) }
        return RefreshEnd.DONE
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    private suspend fun isPutOff() = tasks.all().getValue(ID).run { !running || isPlannedAgain }

    /**
     * What plays ends [after] the app looked for what is late, its stream closing once the run that gave way is over: what runs then has to wait for it.
     * [onceAsked] is run once the end of what plays has asked for what is late.
     */
    private suspend fun TestScope.endOfPlayback(after: Duration, onceAsked: suspend () -> Unit = {}) {
        isStreamOpen.value = true
        val playback = backgroundScope.launch { priority.playing() }
        runCurrent()
        schedule.catchUp()
        pass(after)
        assertEquals("while something plays", emptyList<Pair<Instant, Boolean>>(), asked)

        playback.cancelAndJoin()
        backgroundScope.launch { schedule.catchUp() }
        pass(READING)
        onceAsked()
        pass(CLOSING)
        assertEquals("beside a stream that is still open", emptyList<Pair<Instant, Boolean>>(), asked)
        isStreamOpen.value = false
        pass(1.minutes)

        assertEquals("asked for once, $after after", listOf(false), asked.map { it.second })
        assertEquals("one at a time", 1, mostAtOnce)
        pass(23.hours)
        assertEquals("not a second time", 1, asked.size)
    }

    @Test
    fun aListThatHasNotPutItselfOffYetIsAskedForOnceTheStreamIsClosed() = test.runTest {
        endOfPlayback(after = GIVING_WAY / 2) { assertEquals("put off already", false, isPutOff()) }
    }

    /** The end of what plays waits for the plans that put it off, then finds the run at what was renamed. */
    @Test
    fun aListWhoseRunLooksForWhatWasRenamedIsAskedForOnceTheStreamIsClosed() = test.runTest {
        endOfPlayback(after = GIVING_WAY + READING / 2) {
            assertEquals("put off, its run under way", true to true, tasks.all().getValue(ID).run { running to isPlannedAgain })
        }
    }

    @Test
    fun aListThatHasPutItselfOffIsAskedForOnceTheStreamIsClosed() = test.runTest { endOfPlayback(after = 1.minutes) }

    /** Nothing ends: it is tried again no more often than before. */
    @Test
    fun aListIsNotTriedAgainAndAgainWhileSomethingPlays() = test.runTest {
        backgroundScope.launch { priority.playing() }
        runCurrent()
        schedule.catchUp()
        backgroundScope.launch { schedule.catchUp() }
        pass(1.minutes)

        val next = tasks.all().getValue(ID).next!!
        assertEquals(emptyList<Pair<Instant, Boolean>>(), asked)
        assertEquals(true, next - clock.now() > 28.minutes)
    }

    private companion object {
        const val ID = "fictive-source"
        val START = Instant.fromEpochSeconds(1_700_000_000)
        val READING = 100.milliseconds

        /** What an import takes to stop, between two of what it writes. */
        val GIVING_WAY = 1.seconds
        val DOWNLOAD = 3.seconds
        val RENAMES = 10.seconds
        val CLOSING = 15.seconds
    }
}
