package io.github.zimbrel.qorvel.core.overlay

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class HybridLogicalClockTest {

    private class SettableClock(var instant: Instant) : Clock {
        override fun now(): Instant = instant
    }

    private class InMemoryLastHlcStore(var last: Hlc? = null) : LastHlcStore {
        override suspend fun load(): Hlc? = last
        override suspend fun save(hlc: Hlc) {
            last = hlc
        }
    }

    private val build = Instant.fromEpochMilliseconds(1_797_000_000_000)
    private val start = build + 1.days
    private val wall = SettableClock(start)
    private val store = InMemoryLastHlcStore()
    private val hlc = HybridLogicalClock(DEVICE, wall, build, store)

    private suspend fun issue(): Hlc = assertIs<HlcResult.Issued>(hlc.now()).hlc

    @Test
    fun advancingClockGivesPhysicalTimeAndCounterZero() = runTest {
        val first = issue()
        wall.instant = start + 1.minutes
        val second = issue()

        assertEquals(Hlc(start.toEpochMilliseconds(), 0, DEVICE), first)
        assertEquals(Hlc((start + 1.minutes).toEpochMilliseconds(), 0, DEVICE), second)
    }

    @Test
    fun frozenClockRaisesTheCounter() = runTest {
        val issued = List(3) { issue() }

        assertEquals(listOf(0, 1, 2), issued.map { it.counter })
        assertTrue(issued.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun clockGoingBackNeverMakesTheHlcGoBack() = runTest {
        val first = issue()
        wall.instant = start - 1.minutes
        val second = issue()

        assertTrue(second > first)
        assertEquals(first.physicalMillis, second.physicalMillis)
        assertEquals(first.counter + 1, second.counter)
    }

    @Test
    fun clockBeforeTheBuildDateIsRefusedWithoutException() = runTest {
        wall.instant = Instant.fromEpochMilliseconds(0)

        val result = hlc.now()

        assertEquals(HlcResult.ClockBeforeBuild(0, build.toEpochMilliseconds()), result)
        assertNull(store.last)
    }

    @Test
    fun everyIssuedHlcIsPersistedBeforeItIsReturned() = runTest {
        val issued = issue()

        assertEquals(issued, store.last)
    }

    @Test
    fun lastPersistedHlcIsReadBack() = runTest {
        val persisted = Hlc((start + 10.minutes).toEpochMilliseconds(), 7, DEVICE)
        store.last = persisted

        val next = issue()

        assertTrue(next > persisted)
    }

    @Test
    fun foreignHlcFarAheadIsFollowedWithoutBound() = runTest {
        val remote = Hlc((start + 365.days).toEpochMilliseconds(), 3, "other")

        val received = assertIs<HlcResult.Issued>(hlc.receive(remote)).hlc
        val next = issue()

        assertTrue(received > remote)
        assertEquals(DEVICE, received.deviceId)
        assertTrue(next > received)
        assertEquals(next, store.last)
    }

    @Test
    fun foreignHlcBehindDoesNotMakeTheClockGoBack() = runTest {
        val first = issue()
        val remote = Hlc((start - 1.days).toEpochMilliseconds(), 99, "other")

        val received = assertIs<HlcResult.Issued>(hlc.receive(remote)).hlc

        assertTrue(received > first)
        assertTrue(received > remote)
    }

    @Test
    fun foreignHlcAtTheSamePhysicalTimeTakesTheHigherCounter() = runTest {
        val remote = Hlc(start.toEpochMilliseconds(), 5, "other")

        val received = assertIs<HlcResult.Issued>(hlc.receive(remote)).hlc

        assertEquals(Hlc(start.toEpochMilliseconds(), 6, DEVICE), received)
    }

    @Test
    fun receiveIsRefusedTooWhenTheClockIsBeforeTheBuildDate() = runTest {
        wall.instant = Instant.fromEpochMilliseconds(0)

        val result = hlc.receive(Hlc(start.toEpochMilliseconds(), 0, "other"))

        assertIs<HlcResult.ClockBeforeBuild>(result)
        assertNull(store.last)
    }

    @Test
    fun noGreaterValueThanTheLargestOneIsExhaustedNotAnException() = runTest {
        val largest = Hlc(Hlc.MAX_PHYSICAL_MILLIS, Int.MAX_VALUE, "other")

        assertEquals(HlcResult.Exhausted, hlc.receive(largest))
        assertNull(store.last)
    }

    @Test
    fun deviceClockBeyondTheFormatIsExhaustedNotAnException() = runTest {
        wall.instant = Instant.fromEpochMilliseconds(Hlc.MAX_PHYSICAL_MILLIS + 1)

        assertEquals(HlcResult.Exhausted, hlc.now())
        assertNull(store.last)
    }

    @Test
    fun counterOverflowStepsTheTimeInstead() = runTest {
        store.last = Hlc(start.toEpochMilliseconds(), Int.MAX_VALUE, DEVICE)

        assertEquals(Hlc(start.toEpochMilliseconds() + 1, 0, DEVICE), issue())
    }

    @Test
    fun failedSaveReturnsNothingAndDoesNotAdvanceTheClock() = runTest {
        val failing = object : LastHlcStore {
            var fail = true
            var saved: Hlc? = null
            override suspend fun load(): Hlc? = null
            override suspend fun save(hlc: Hlc) {
                check(!fail) { "disk full" }
                saved = hlc
            }
        }
        val clock = HybridLogicalClock(DEVICE, wall, build, failing)

        assertFailsWith<IllegalStateException> { clock.now() }
        failing.fail = false
        val next = assertIs<HlcResult.Issued>(clock.now()).hlc

        assertEquals(Hlc(start.toEpochMilliseconds(), 0, DEVICE), next)
        assertEquals(next, failing.saved)
    }

    private companion object {
        const val DEVICE = "device-a"
    }
}
