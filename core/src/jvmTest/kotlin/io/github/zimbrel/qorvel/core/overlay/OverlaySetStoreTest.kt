package io.github.zimbrel.qorvel.core.overlay

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** The sets of the overlay in a real database, one per device. */
class OverlaySetStoreTest {

    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val devices = mutableListOf<Device>()

    /** A device with its own database, and a clock the tests set. */
    private inner class Device(id: String) {
        var now: Instant = FIXED_INSTANT
        val driver = inMemoryDriver()
        private val database = createDatabase(driver)
        private val clock = object : Clock {
            override fun now() = now
        }
        val store = OverlaySetStore(
            database,
            HybridLogicalClock(id, clock, BUILD, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io)),
            io,
        )

        init {
            devices += this
        }

        /** Every row, tombstones included, as another device receives them. */
        fun rows(): Set<OverlaySetEntry> = driver.executeQuery(
            null,
            "SELECT record_id, element, tag, removed_at FROM overlay_set",
            { cursor ->
                QueryResult.Value(
                    buildSet {
                        while (cursor.next().value) {
                            val tag = checkNotNull(Hlc.decode(cursor.getString(2)!!))
                            add(OverlaySetEntry(cursor.getString(0)!!, cursor.getString(1)!!, tag, cursor.getLong(3)))
                        }
                    },
                )
            },
            0,
        ).value

        fun standing() = rows().filter { it.removedAtMillis == null }

        suspend fun receive(entries: Collection<OverlaySetEntry>) {
            if (entries.isNotEmpty()) assertIs<HlcResult.Issued>(store.merge(entries))
        }

        suspend fun add(vararg elements: String) = assertIs<HlcResult.Issued>(store.add(RECORD, elements.toList())).hlc

        suspend fun remove(vararg elements: String) = assertIs<HlcResult.Issued>(store.remove(RECORD, elements.toList())).hlc

        suspend fun elements() = store.read(RECORD)
    }

    private val a = Device("device-a")
    private val b = Device("device-b")

    @AfterTest
    fun closeDrivers() = devices.forEach { it.driver.close() }

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private suspend fun exchange() {
        b.receive(a.rows())
        a.receive(b.rows())
    }

    @Test
    fun anElementAddedRemovedAndAddedAgainIsPresent() = test {
        val first = a.add("one")
        assertEquals(setOf("one"), a.elements())
        val removal = a.remove("one")
        assertEquals(emptySet(), a.elements())

        val second = a.add("one")

        assertEquals(setOf("one"), a.elements())
        assertEquals(
            setOf(OverlaySetEntry(RECORD, "one", first, removal.physicalMillis), OverlaySetEntry(RECORD, "one", second, null)),
            a.rows(),
        )
    }

    @Test
    fun aRemovalCoversEveryAdditionOfItsElementsAlone() = test {
        a.add("one", "two", "three")
        a.add("one")
        a.store.add("other record", listOf("one"))
        assertEquals(setOf("one", "two", "three"), a.elements())

        a.remove("one", "two")

        assertEquals(setOf("three"), a.elements())
        assertEquals(setOf("one"), a.store.read("other record"))
        assertEquals(3, a.rows().count { it.removedAtMillis != null })
    }

    @Test
    fun removingWhatIsNotThereWritesNothing() = test {
        a.remove("one")
        assertEquals(emptySet(), a.rows())

        a.add("one")
        a.remove("one")
        val removed = a.rows()
        a.now += 1.days
        a.remove("one")

        assertEquals(removed, a.rows())
    }

    @Test
    fun anAdditionTheRemovalHadNotSeenStays() = test {
        a.add("one")
        exchange()

        b.add("one")
        // The removal is later by its clock: only what it saw counts.
        a.now += 1.days
        a.remove("one")
        assertEquals(emptySet(), a.elements())
        exchange()

        assertEquals(setOf("one"), a.elements())
        assertEquals(a.rows(), b.rows())
        a.remove("one")
        exchange()
        assertEquals(emptySet(), b.elements())
    }

    @Test
    fun aRemovalReceivedBeforeItsAdditionHolds() = test {
        a.add("one")
        val addition = a.rows()
        a.remove("one")

        b.receive(a.rows())
        b.receive(addition)

        assertEquals(emptySet(), b.elements())
        assertEquals(a.rows(), b.rows())
    }

    @Test
    fun theLatestOfTwoRemovalsStaysOnBothDevices() = test {
        a.add("one")
        exchange()
        b.now += 1.days
        a.remove("one")
        val latest = b.remove("one")
        exchange()

        assertEquals(listOf(latest.physicalMillis), a.rows().map { it.removedAtMillis })
        assertEquals(a.rows(), b.rows())
    }

    /** An element is present when one of its additions was removed by no device that had seen it, whatever the exchanges. */
    @Test
    fun devicesThatExchangeInAnyOrderEndAlike() = test {
        val random = Random(SEED)
        val all = listOf(a, b, Device("device-c"))
        repeat(25) { round ->
            // New elements each round: the databases are kept.
            val elements = List(3) { "$round-$it" }
            val additions = mutableSetOf<Pair<String, Hlc>>()
            val removals = mutableSetOf<Pair<String, Hlc>>()
            repeat(25) {
                val device = all.random(random)
                device.now = FIXED_INSTANT + random.nextLong(-3, 3).milliseconds
                val element = elements.random(random)
                when (random.nextInt(3)) {
                    0 -> additions += element to assertIs<HlcResult.Issued>(device.store.add(RECORD, listOf(element))).hlc
                    1 -> {
                        removals += device.standing().filter { it.element == element }.map { element to it.tag }
                        device.remove(element)
                    }
                    // Part of what another device knows, as a cut delivery.
                    else -> device.receive(all.random(random).rows().filter { random.nextBoolean() })
                }
            }
            val known = all.flatMap { it.rows() }
            all.forEach { device -> (known + known.take(5)).shuffled(random).chunked(1 + random.nextInt(40)).forEach { device.receive(it) } }

            val expected = (additions - removals).map { it.first }.toSet()
            all.forEach { device ->
                assertEquals(all.first().rows(), device.rows())
                assertEquals(expected, device.elements().filter { it in elements }.toSet())
            }
        }
    }

    /** The tables and [OverlaySet], which the web holds its sets in, follow the same rules. */
    @Test
    fun theTablesHoldWhatTheSetInMemoryHolds() = test {
        val random = Random(SEED)
        val inMemory = mutableMapOf(a to OverlaySet(RECORD), b to OverlaySet(RECORD))
        repeat(300) {
            val (device, other) = listOf(a, b).shuffled(random)
            val set = inMemory.getValue(device)
            device.now = FIXED_INSTANT + random.nextLong(-3, 3).milliseconds
            val element = "${random.nextInt(4)}"
            inMemory[device] = when (random.nextInt(3)) {
                0 -> set.added(element, device.add(element))
                1 -> set.removed(element, device.remove(element).physicalMillis)
                else -> other.rows().filter { random.nextBoolean() }.let { received ->
                    device.receive(received)
                    set.mergedWith(received)
                }
            }
            assertEquals(inMemory.getValue(device).entries, device.rows())
            assertEquals(inMemory.getValue(device).elements, device.elements())
        }
    }

    @Test
    fun aLocalWriteIsLaterThanWhatWasReceivedFarAhead() = test {
        val ahead = (FIXED_INSTANT + 365.days).toEpochMilliseconds()
        a.receive(listOf(OverlaySetEntry(RECORD, "one", Hlc(ahead, 3, "zz"), null)))
        assertTrue(a.add("two") > Hlc(ahead, 3, "zz"))

        // The tag is old, the removal ahead: its counter is unknown, so the next write is past its millisecond.
        b.receive(listOf(OverlaySetEntry(RECORD, "one", Hlc(1, 0, "zz"), ahead)))
        assertTrue(b.add("two").physicalMillis > ahead)
    }

    @Test
    fun aClockBeforeTheBuildWritesNothing() = test {
        b.add("one")
        a.receive(b.rows())
        val before = a.rows()
        a.now = BUILD - 1.days

        assertIs<HlcResult.ClockBeforeBuild>(a.store.add(RECORD, listOf("two")))
        assertIs<HlcResult.ClockBeforeBuild>(a.store.remove(RECORD, listOf("one")))
        assertIs<HlcResult.ClockBeforeBuild>(a.store.merge(listOf(OverlaySetEntry(RECORD, "three", Hlc(1, 0, "zz"), null))))

        assertEquals(before, a.rows())
    }

    @Test
    fun aValueTheClockCannotFollowWritesNothing() = test {
        val fine = OverlaySetEntry(RECORD, "one", Hlc(1, 0, "zz"), null)
        val forged = OverlaySetEntry(RECORD, "two", Hlc(Hlc.MAX_PHYSICAL_MILLIS, Int.MAX_VALUE, "zz"), null)

        assertEquals(HlcResult.Exhausted, a.store.merge(listOf(fine, forged)))

        assertEquals(emptySet(), a.rows())
        a.add("one")
    }

    @Test
    fun aGestureIsWrittenWholeOrNotAtAll() = test {
        a.driver.execute(
            null,
            "CREATE TRIGGER refuse BEFORE INSERT ON overlay_set WHEN NEW.element = 'two' BEGIN SELECT RAISE(ABORT, 'fictive'); END",
            0,
        )
        assertFailsWith<Exception> { a.add("one", "two") }
        assertEquals(emptySet(), a.rows())

        a.add("one", "three")
        a.driver.execute(
            null,
            "CREATE TRIGGER keep BEFORE UPDATE ON overlay_set WHEN NEW.element = 'three' BEGIN SELECT RAISE(ABORT, 'fictive'); END",
            0,
        )
        assertFailsWith<Exception> { a.remove("one", "three") }
        assertEquals(setOf("one", "three"), a.elements())
    }

    private companion object {
        const val RECORD = "favourites"
        const val SEED = 7
        val BUILD = FIXED_INSTANT - 30.days
    }
}
