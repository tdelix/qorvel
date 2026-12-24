package io.github.zimbrel.qorvel.core.overlay

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class AuthorClockGuardTest {
    private class SettableClock(var instant: Instant) : Clock {
        override fun now(): Instant = instant
    }

    private class InMemorySkewStore(var skew: Long? = null) : ClockSkewStore {
        override suspend fun load(): Long? = skew

        override suspend fun save(skewMillis: Long) {
            skew = skewMillis
        }
    }

    private class InMemoryLastHlcStore : LastHlcStore {
        var last: Hlc? = null

        override suspend fun load(): Hlc? = last

        override suspend fun save(hlc: Hlc) {
            last = hlc
        }
    }

    private val build = Instant.fromEpochMilliseconds(1_797_000_000_000)
    private val start = build + 1.days
    private val wall = SettableClock(start)
    private val skewStore = InMemorySkewStore()
    private val guard = AuthorClockGuard(wall, skewStore)

    @Test
    fun aClockWithinFiveMinutesOfTheStorageMayWrite() = runTest {
        guard.observe(start + 4.minutes + 59.seconds)
        assertEquals(AuthorClock.Right(299_000), guard.check())
        guard.observe(start - 5.minutes)
        assertEquals(AuthorClock.Right(-300_000), guard.check())
    }

    @Test
    fun aClockMoreThanFiveMinutesOffEitherWayIsWrong() = runTest {
        guard.observe(start + 5.minutes + 1.seconds)
        assertEquals(AuthorClock.Wrong(301_000), guard.check())
        guard.observe(start - 6.minutes)
        assertEquals(AuthorClock.Wrong(-360_000), guard.check())
    }

    @Test
    fun offlineTheSkewOfTheLastContactStillApplies() = runTest {
        guard.observe(start - 1.days)
        wall.instant = start + 3.days
        assertEquals(AuthorClock.Wrong(-86_400_000), guard.check())
    }

    @Test
    fun theSkewSurvivesARestartAndANewContactReplacesIt() = runTest {
        guard.observe(start + 1.days)
        val restarted = AuthorClockGuard(wall, skewStore)
        assertEquals(AuthorClock.Wrong(86_400_000), restarted.check())
        restarted.observe(start + 1.seconds)
        assertEquals(AuthorClock.Right(1_000), restarted.check())
        assertEquals(AuthorClock.Right(1_000), AuthorClockGuard(wall, skewStore).check())
    }

    @Test
    fun beforeAnyContactNothingIsKnownAndTheWriteGoesThrough() = runTest {
        assertEquals(AuthorClock.Right(null), guard.check())
    }

    @Test
    fun aWrongClockIssuesNothingAndSavesNothing() = runTest {
        val lastStore = InMemoryLastHlcStore()
        val hlc = HybridLogicalClock("device", wall, build, lastStore)
        guard.observe(start + 1.days)
        assertEquals(AuthoredStamp.WrongClock(86_400_000), hlc.stampAsAuthor(guard))
        assertEquals(null, lastStore.last)
        guard.observe(start)
        assertIs<AuthoredStamp.Stamped>(hlc.stampAsAuthor(guard))
    }

    @Test
    fun theClockOfTheBuildStillRefusesAfterTheGuardLetsThrough() = runTest {
        val hlc = HybridLogicalClock("device", wall, start + 1.days, InMemoryLastHlcStore())
        assertIs<AuthoredStamp.Refused>(hlc.stampAsAuthor(guard))
    }
}
