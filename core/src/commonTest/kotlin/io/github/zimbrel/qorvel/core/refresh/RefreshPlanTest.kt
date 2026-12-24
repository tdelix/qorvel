package io.github.zimbrel.qorvel.core.refresh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** When something is to be refreshed next. */
class RefreshPlanTest {

    private fun plan(every: Duration = 24.hours, refreshedAt: Instant? = REFRESHED) =
        RefreshPlan("id", every.inWholeMilliseconds, refreshedAt?.toEpochMilliseconds(), CREATED.toEpochMilliseconds())

    @Test
    fun anIntervalIsNeverShorterThanSixHours() {
        assertEquals(6.hours, plan(every = 1.hours).interval)
        assertEquals(6.hours, plan(every = Duration.ZERO).interval)
        assertEquals(24.hours, plan().interval)
        assertFalse(plan(every = 1.hours).isDue(REFRESHED + 5.hours))
    }

    @Test
    fun itIsDueOneIntervalAfterTheLastRefresh() {
        assertEquals(REFRESHED + 24.hours, plan().dueAt(REFRESHED + 1.hours))
        assertFalse(plan().isDue(REFRESHED + 24.hours - 1.minutes))
        assertTrue(plan().isDue(REFRESHED + 24.hours))
    }

    /** The screens import a new source at once: its first refresh is the one after. */
    @Test
    fun neverRefreshedItIsDueOneIntervalAfterItWasAdded() {
        assertFalse(plan(refreshedAt = null).isDue(CREATED + 1.minutes))
        assertEquals(CREATED + 24.hours, plan(refreshedAt = null).dueAt(CREATED))
    }

    /** A box that was years ahead would otherwise wait for years. */
    @Test
    fun aRefreshDatedInTheFutureIsDueNow() {
        val now = REFRESHED - 1.minutes
        assertEquals(now, plan().dueAt(now))
        assertTrue(plan().isDue(now))
    }

    private fun guide(refreshedAt: Instant? = null, checkedAt: Instant? = refreshedAt, failures: Long = 0) =
        RefreshPlan("id", 12.hours.inWholeMilliseconds, refreshedAt?.toEpochMilliseconds(), null, checkedAt?.toEpochMilliseconds(), failures)

    /** Nothing but its task is sure to import it. */
    @Test
    fun whatNoScreenImportsIsDueAtOnceAndAwaited() {
        assertEquals(CREATED, guide().dueAt(CREATED))
        assertTrue(guide().isAwaited)
        assertFalse(guide(REFRESHED).isAwaited)
        assertFalse(plan(refreshedAt = null).isAwaited, "its screen imports it")
        assertEquals(REFRESHED + 12.hours, guide(REFRESHED).dueAt(REFRESHED))
    }

    @Test
    fun eachFailureDoublesTheWaitUpToTheInterval() {
        val waits = (1L..8L).map { guide(REFRESHED - 20.hours, checkedAt = REFRESHED, failures = it).dueAt(REFRESHED) - REFRESHED }

        assertEquals(listOf(15.minutes, 30.minutes, 1.hours, 2.hours, 4.hours, 8.hours, 12.hours, 12.hours), waits)
        assertEquals(REFRESHED + 12.hours, guide(checkedAt = REFRESHED, failures = Long.MAX_VALUE).dueAt(REFRESHED))
    }

    /** Two guides that keep taking a channel from each other must not be downloaded one after the other for good. */
    @Test
    fun whatIsAskedAgainWaitsAnHourAfterTheLastImport() {
        assertEquals(REFRESHED + 1.hours, guide(checkedAt = REFRESHED).dueAt(REFRESHED + 1.minutes))
        assertTrue(guide(checkedAt = REFRESHED).isDue(REFRESHED + 1.hours))
    }

    /** Refreshed by hand in vain, a source that is not late does not become so. */
    @Test
    fun aSourceThatFailedIsNeverDueSoonerForIt() {
        fun source(failedAt: Instant, failures: Long) =
            RefreshPlan("id", 24.hours.inWholeMilliseconds, REFRESHED.toEpochMilliseconds(), CREATED.toEpochMilliseconds(), failedAt.toEpochMilliseconds(), failures)

        assertEquals(REFRESHED + 24.hours, source(REFRESHED + 1.hours, failures = 1).dueAt(REFRESHED + 2.hours))
        assertEquals(REFRESHED + 30.hours + 15.minutes, source(REFRESHED + 30.hours, failures = 1).dueAt(REFRESHED + 30.hours))
        assertEquals(REFRESHED + 54.hours, source(REFRESHED + 30.hours, RefreshPlan.HOPELESS).dueAt(REFRESHED + 30.hours))
    }

    @Test
    fun aTryDatedInTheFutureIsDueNow() {
        val now = REFRESHED - 1.minutes
        assertEquals(now, guide(checkedAt = REFRESHED, failures = 3).dueAt(now))
        assertEquals(now, guide(checkedAt = REFRESHED).dueAt(now))
    }

    private companion object {
        val CREATED = Instant.fromEpochMilliseconds(1_797_000_000_000)
        val REFRESHED = CREATED + 72.hours
    }
}
