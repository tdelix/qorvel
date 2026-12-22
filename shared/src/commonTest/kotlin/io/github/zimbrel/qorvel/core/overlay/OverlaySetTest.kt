package io.github.zimbrel.qorvel.core.overlay

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OverlaySetTest {

    private val empty = OverlaySet(RECORD)

    private fun tag(time: Long, device: String = "a") = Hlc(time, 0, device)

    @Test
    fun anElementAddedRemovedAndAddedAgainIsPresent() {
        val removed = empty.added("one", tag(1)).removed("one", 2)
        assertEquals(emptySet(), removed.elements)

        val again = removed.added("one", tag(3))

        assertEquals(setOf("one"), again.elements)
        assertEquals(setOf(OverlaySetEntry(RECORD, "one", tag(1), 2), OverlaySetEntry(RECORD, "one", tag(3), null)), again.entries)
    }

    @Test
    fun aRemovalCoversEveryAdditionOfItsElementAloneAndKeepsOlderDates() {
        val set = empty.added("one", tag(1)).removed("one", 2).added("one", tag(3)).added("one", tag(3, "b")).added("two", tag(3))

        val removed = set.removed("one", 9)

        assertEquals(setOf("two"), removed.elements)
        assertEquals(listOf(2L, 9L, 9L), removed.entries.filter { it.element == "one" }.map { it.removedAtMillis })
        assertEquals(removed, removed.removed("one", 10))
        assertEquals(empty, empty.removed("one", 1))
    }

    @Test
    fun anAdditionTheRemovalHadNotSeenStays() {
        val common = empty.added("one", tag(1))
        val here = common.removed("one", 100)
        val there = common.added("one", tag(2, "b"))

        assertEquals(setOf("one"), here.mergedWith(there.entries).elements)
        assertEquals(here.mergedWith(there.entries), there.mergedWith(here.entries))
    }

    @Test
    fun aRemovalReceivedBeforeItsAdditionHolds() {
        val added = empty.added("one", tag(1))
        val removed = added.removed("one", 2)

        assertEquals(removed, empty.mergedWith(removed.entries).mergedWith(added.entries))
    }

    @Test
    fun theMergeIsCommutativeAssociativeAndIdempotent() {
        val random = Random(SEED)
        repeat(5_000) {
            val (a, b, c) = List(3) { random.nextSet() }
            assertEquals(a.mergedWith(b.entries), b.mergedWith(a.entries), "${a.entries}, ${b.entries}")
            assertEquals(
                a.mergedWith(b.entries).mergedWith(c.entries),
                a.mergedWith(b.mergedWith(c.entries).entries),
                "${a.entries}, ${b.entries}, ${c.entries}",
            )
            assertEquals(a, a.mergedWith(a.entries))
            assertEquals(a, a.mergedWith(empty.entries))
        }
    }

    /** What was exchanged, how often and in what order does not matter, once everyone received everything. */
    @Test
    fun devicesThatExchangeInAnyOrderEndAlike() {
        val random = Random(SEED)
        repeat(300) {
            val devices = MutableList(3) { empty }
            val clocks = MutableList(3) { Hlc(0, 0, "device-$it") }
            repeat(20) {
                val device = random.nextInt(3)
                val element = "e${random.nextInt(3)}"
                val hlc = (HlcStep.next(random.nextLong(5), listOf(clocks[device]), "device-$device") as HlcResult.Issued).hlc
                clocks[device] = hlc
                devices[device] = when (random.nextInt(3)) {
                    0 -> devices[device].added(element, hlc)
                    1 -> devices[device].removed(element, hlc.physicalMillis)
                    else -> devices[device].mergedWith(devices.random(random).entries.filter { random.nextBoolean() })
                }
            }
            val known = devices.flatMap { it.entries }
            val ends = devices.map { device ->
                (known + known.take(5)).shuffled(random).chunked(1 + random.nextInt(8)).fold(device) { set, entries -> set.mergedWith(entries) }
            }
            assertEquals(1, ends.toSet().size)
        }
    }

    @Test
    fun anAdditionToAnotherSetIsRefused() {
        assertFailsWith<IllegalArgumentException> { empty.mergedWith(listOf(OverlaySetEntry("other", "one", tag(1), null))) }
    }

    @Test
    fun itsTextNamesNoElement() = assertEquals("OverlaySet(1 additions)", empty.added("one", tag(1)).toString())

    private companion object {
        const val RECORD = "record"
        const val SEED = 11

        /** Drawn from few values, so that the sets share additions, removed in one and not in the other. */
        fun Random.nextSet() = OverlaySet(RECORD).mergedWith(
            List(nextInt(5)) {
                OverlaySetEntry(RECORD, "e${nextInt(2)}", Hlc(nextLong(2), 0, "d${nextInt(2)}"), nextLong(4).takeIf { it > 0 })
            },
        )
    }
}
