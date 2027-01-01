package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Which task each source has, and when it is next. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RefreshScheduleTest {

    private val clock = TestClock(NOW)
    private val tasks = FakeRefreshTasks()
    private val plans = MutableStateFlow<List<RefreshPlan>>(emptyList())
    private val refreshes = RefreshSchedule(plans, tasks, clock)

    private fun source(id: String, refreshed: Duration? = null, added: Duration = 100.hours, every: Duration = 24.hours) =
        RefreshPlan(id, every.inWholeMilliseconds, refreshed?.let { (NOW - it).toEpochMilliseconds() }, (NOW - added).toEpochMilliseconds())

    private fun TestScope.follow() {
        backgroundScope.launch { refreshes.follow() }
        runCurrent()
    }

    /** Its screen imports it: a task at once would download it a second time. */
    @Test
    fun aSourceJustAddedIsPlannedForItsNextPeriod() = runTest {
        follow()
        plans.value = listOf(source("new", added = Duration.ZERO))
        runCurrent()

        assertEquals(mapOf("new" to RefreshTask(24.hours, NOW + 24.hours)), tasks.tasks)
    }

    @Test
    fun aTaskStartsSixHoursApartAtLeast() = runTest {
        plans.value = listOf(source("often", refreshed = 1.hours, every = 1.hours))
        follow()

        assertEquals(RefreshTask(6.hours, NOW + 5.hours), tasks.tasks["often"])
    }

    /** Sources of an earlier version of the app, or whose database was put back. */
    @Test
    fun aLateSourceWithoutATaskGetsOneForNow() = runTest {
        plans.value = listOf(source("late", refreshed = 30.hours))
        follow()

        assertEquals(true, tasks.next("late")!! <= NOW)
    }

    @Test
    fun aSourceGoneLosesItsTask() = runTest {
        tasks.tasks["before"] = RefreshTask(24.hours, NOW)
        plans.value = listOf(source("kept", refreshed = 1.hours), source("gone", refreshed = 1.hours))
        follow()
        assertEquals(setOf("kept", "gone"), tasks.tasks.keys)

        plans.value = listOf(source("kept", refreshed = 1.hours))
        runCurrent()

        assertEquals(setOf("kept"), tasks.tasks.keys)
    }

    @Test
    fun whatIsRightIsLeftAlone() = runTest {
        tasks.tasks["fresh"] = RefreshTask(24.hours, NOW + 23.hours)
        plans.value = listOf(source("fresh", refreshed = 1.hours))
        follow()

        assertEquals(emptyList<String>(), tasks.changed)
    }

    /** The user imported it again, or chose another interval. */
    @Test
    fun aRefreshMeanwhileOrAnotherIntervalMovesTheNextOne() = runTest {
        plans.value = listOf(source("moved", refreshed = 20.hours))
        follow()
        assertEquals(NOW + 4.hours, tasks.next("moved"))

        plans.value = listOf(source("moved", refreshed = Duration.ZERO))
        runCurrent()
        assertEquals(NOW + 24.hours, tasks.next("moved"))

        plans.value = listOf(source("moved", refreshed = Duration.ZERO, every = 12.hours))
        runCurrent()
        assertEquals(RefreshTask(12.hours, NOW + 12.hours), tasks.tasks["moved"])
    }

    /** A task tried again keeps its growing wait: it must not start over. */
    @Test
    fun aLateSourceKeepsTheWaitOfItsTaskUntilTheAppIsOpened() = runTest {
        tasks.tasks["late"] = RefreshTask(24.hours, NOW + 80.minutes)
        tasks.tasks["fresh"] = RefreshTask(24.hours, NOW + 23.hours)
        plans.value = listOf(source("late", refreshed = 30.hours), source("fresh", refreshed = 1.hours))
        follow()
        assertEquals(emptyList<String>(), tasks.changed)

        refreshes.catchUp()

        assertEquals(listOf("late"), tasks.changed)
        assertEquals(NOW, tasks.next("late"))
    }

    @Test
    fun aRunUnderWayIsNotAskedForAgain() = runTest {
        tasks.tasks["late"] = RefreshTask(24.hours, next = null, running = true)
        plans.value = listOf(source("late", refreshed = 30.hours))

        refreshes.catchUp()

        assertEquals(emptyList<String>(), tasks.changed)
    }

    /** Another source, one refreshed or deleted meanwhile keep their own time. */
    @Test
    fun aTaskThatGaveWayComesBackHalfAnHourLaterWhileItsSourceIsLate() = runTest {
        plans.value = listOf(source("late", refreshed = 30.hours), source("other", refreshed = 30.hours), source("fresh", refreshed = 1.hours))
        tasks.tasks["late"] = RefreshTask(24.hours, next = null, running = true)

        listOf("late", "fresh", "gone").forEach { refreshes.postpone(it) }

        assertEquals(mapOf("late" to RefreshTask(24.hours, NOW + 30.minutes)), tasks.tasks)
        assertEquals(listOf("late"), tasks.changed)
    }

    private fun guide(id: String, refreshed: Duration?, checked: Duration? = refreshed) = RefreshPlan(
        id, 12.hours.inWholeMilliseconds, refreshed?.let { (NOW - it).toEpochMilliseconds() }, null, checked?.let { (NOW - it).toEpochMilliseconds() },
    )

    /** Its source gained a channel, or its address changed: the half day left to its task is not waited for. */
    @Test
    fun whatLacksSomethingFromNowOnIsAskedForAtOnce() = runTest {
        plans.value = listOf(guide("lacking", refreshed = 2.hours), guide("running", refreshed = 2.hours), guide("whole", refreshed = 2.hours))
        follow()
        tasks.tasks["running"] = RefreshTask(12.hours, next = null, running = true)
        tasks.changed.clear()

        plans.value = listOf(guide("lacking", null, checked = 2.hours), guide("running", null, checked = 2.hours), guide("whole", refreshed = 2.hours))
        runCurrent()

        assertEquals(listOf("lacking"), tasks.changed)
        assertEquals(true, tasks.next("lacking")!! <= NOW)
    }

    /** It gave way to a playback, or gave nothing that another run would change: a change of another guide is no reason to run it. */
    @Test
    fun whatStillLacksSomethingKeepsItsWait() = runTest {
        tasks.tasks["lacking"] = RefreshTask(12.hours, NOW + 30.minutes)
        plans.value = listOf(guide("lacking", null))
        follow()
        plans.value = listOf(guide("lacking", null), guide("other", refreshed = 1.hours))
        runCurrent()

        assertEquals(listOf("other"), tasks.changed)
    }

    @Test
    fun aGuideJustAddedIsAskedForAtOnce() = runTest {
        follow()
        plans.value = listOf(guide("new", null))
        runCurrent()

        assertEquals(RefreshTask(12.hours, NOW), tasks.tasks["new"])
    }

    @Test
    fun tasksThatCannotBeReadAreTriedAgainLater() = runTest {
        tasks.failures = 1
        plans.value = listOf(source("kept", refreshed = 1.hours))
        follow()
        assertNull(tasks.next("kept"))

        advanceTimeBy(11.minutes)
        runCurrent()

        assertEquals(NOW + 23.hours, tasks.next("kept"))
    }

    private companion object {
        val NOW = Instant.fromEpochMilliseconds(1_797_069_600_000)
    }
}
