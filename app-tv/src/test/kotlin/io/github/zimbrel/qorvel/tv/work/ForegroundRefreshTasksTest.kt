package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The refreshes run in the app, in front only: behind it, another app may use the same account. Virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundRefreshTasksTest {
    private val test = TestScope()
    private val clock = object : Clock {
        override fun now(): Instant = START + test.testScheduler.currentTime.milliseconds
    }
    private val inFront = MutableStateFlow(true)
    private val runs = mutableListOf<Instant>()
    private val stopped = mutableListOf<Instant>()
    private var refresh: suspend () -> RefreshEnd = { RefreshEnd.DONE }
    private val tasks = ForegroundRefreshTasks(test.backgroundScope, inFront, clock) {
        runs += clock.now()
        try {
            refresh()
        } catch (e: CancellationException) {
            stopped += clock.now()
            throw e
        }
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    private fun next(): Instant = runBlocking { tasks.all().getValue(ID).next!! }

    @Test
    fun aTaskRunsAtItsTimeWhileTheAppIsInFrontOnly() = test.runTest {
        inFront.value = false
        tasks.plan(ID, 6.hours, START)
        pass(1.hours)
        assertEquals("behind another app", emptyList<Instant>(), runs)

        inFront.value = true
        runCurrent()
        assertEquals(listOf(START + 1.hours), runs)
        assertEquals(START + 7.hours, next())

        pass(6.hours)
        assertEquals(listOf(START + 1.hours, START + 7.hours), runs)
    }

    @Test
    fun aRunStopsWhenTheAppGoesBehindAndEndsOnceItIsBack() = test.runTest {
        refresh = { awaitCancellation() }
        tasks.plan(ID, 6.hours, START)
        runCurrent()
        pass(1.minutes)

        inFront.value = false
        runCurrent()
        assertEquals(listOf(START + 1.minutes), stopped)
        assertEquals("still due", START, next())

        refresh = { RefreshEnd.DONE }
        pass(1.hours)
        assertEquals(1, runs.size)
        inFront.value = true
        runCurrent()
        assertEquals(2, runs.size)
        assertEquals(START + 1.hours + 1.minutes + 6.hours, next())
    }

    /** Its requests stopped as the app went behind another, before the run was: no failure, no try spent. */
    @Test
    fun aRunStoppedByItsRequestsIsDueStillWithoutATrySpent() = test.runTest {
        refresh = { inFront.value = false; RefreshEnd.STOPPED }
        tasks.plan(ID, 6.hours, START)
        runCurrent()
        assertEquals(1, runs.size)
        assertEquals(START, next())
        assertEquals(0, runBlocking { tasks.all().getValue(ID).tries })

        refresh = { RefreshEnd.DONE }
        inFront.value = true
        runCurrent()
        assertEquals(2, runs.size)
        assertEquals(START + 6.hours, next())
    }

    @Test
    fun aFailureIsTriedAgainLaterEachTimeThenAtTheNextPeriod() = test.runTest {
        refresh = { RefreshEnd.TRY_AGAIN }
        tasks.plan(ID, 6.hours, START)
        runCurrent()
        val waits = mutableListOf<Duration>()
        repeat(ForegroundRefreshTasks.MAX_RETRIES + 1) {
            val wait = next() - clock.now()
            waits += wait
            pass(wait)
        }
        assertEquals(listOf(10, 20, 40, 80, 160).map { it.minutes } + 6.hours, waits)
    }

    @Test
    fun aTaskCancelledStopsItsRunAndRunsNoMore() = test.runTest {
        refresh = { awaitCancellation() }
        tasks.plan(ID, 6.hours, START)
        runCurrent()

        tasks.cancel(ID)
        runCurrent()
        pass(1.days)

        assertEquals(1, runs.size)
        assertEquals(1, stopped.size)
    }

    /** A list late for a day, whose first run gives way, then goes on until [end]; the others last. */
    private fun givingWay(schedule: RefreshSchedule, beforeItIsPutOff: CompletableDeferred<Unit>, end: CompletableDeferred<Unit>) {
        refresh = {
            if (runs.size == 1) {
                beforeItIsPutOff.await()
                schedule.postpone(ID)
                end.await()
            }
            RefreshEnd.DONE
        }
    }

    private fun late() = RefreshSchedule(flowOf(listOf(RefreshPlan(ID, 24.hours.inWholeMilliseconds, (START - 25.hours).toEpochMilliseconds(), createdAt = null))), tasks, clock)

    /** What played is over before the run that gave way to it has put itself off. */
    @Test
    fun aRunAskedForAgainWhileItGivesWayRunsAgainAtItsEnd() = test.runTest {
        val schedule = late()
        val putOff = CompletableDeferred<Unit>()
        givingWay(schedule, putOff, end = CompletableDeferred(Unit))
        schedule.catchUp()
        runCurrent()

        schedule.catchUp()
        putOff.complete(Unit)
        runCurrent()

        assertEquals(listOf(START, START), runs)
        assertEquals(START + 24.hours, next())
    }

    /** The same, once it has put itself off, with something left to do. */
    @Test
    fun aRunAskedForAgainOnceItIsPutOffRunsAgainAtItsEnd() = test.runTest {
        val schedule = late()
        val end = CompletableDeferred<Unit>()
        givingWay(schedule, beforeItIsPutOff = CompletableDeferred(Unit), end)
        schedule.catchUp()
        runCurrent()

        schedule.catchUp()
        end.complete(Unit)
        runCurrent()

        assertEquals(listOf(START, START), runs)
        assertEquals(START + 24.hours, next())
    }

    /** Nothing ended meanwhile: it does not start over as long as what it gives way to goes on. */
    @Test
    fun aRunThatGivesWayIsNotAskedForAgainByItself() = test.runTest {
        val schedule = late()
        givingWay(schedule, beforeItIsPutOff = CompletableDeferred(Unit), end = CompletableDeferred(Unit))
        schedule.catchUp()
        runCurrent()

        assertEquals(listOf(START), runs)
        assertEquals(START + RefreshSchedule.YIELD, next())
    }

    private companion object {
        const val ID = "fictive-source"
        val START = Instant.fromEpochSeconds(1_700_000_000)
    }
}
