package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class RecentRemovalsTest {

    private val driver = inMemoryDriver()
    private val removals = RecentRemovals(DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT)))

    /** The keys of the providers hold whatever they like. */
    private val a = Channel("s", "a:1/x")
    private val b = Channel("s", "b")
    private val other = Channel("t", "a:1/x")

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun eachProfileHasItsOwn() = runTest {
        removals.add("p1", listOf(a, b))
        removals.add("p2", listOf(other))
        removals.add("p10", listOf(b))
        assertEquals(setOf(a, b), removals.of("p1"))
        assertEquals(setOf(other), removals.follow("p2").first())
        removals.remove("p1", listOf(b, other))
        assertEquals(setOf(a), removals.follow("p1").first())
        removals.clear("p1")
        assertEquals(listOf(emptySet(), setOf(other), setOf(b)), listOf("p1", "p2", "p10").map(removals::of))
    }

    @Test
    fun aSourceTakesItsChannelsWithIt() {
        removals.add("p1", listOf(a, other))
        removals.add("p2", listOf(b))
        removals.clearOfSource("s")
        assertEquals(listOf(setOf(other), emptySet()), listOf("p1", "p2").map(removals::of))
    }
}
