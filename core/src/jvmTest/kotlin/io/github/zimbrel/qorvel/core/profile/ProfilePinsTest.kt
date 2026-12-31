package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.RecordingDriver
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.profile.PinAttempt.NotSet
import io.github.zimbrel.qorvel.core.profile.PinAttempt.Right
import io.github.zimbrel.qorvel.core.profile.PinAttempt.Waiting
import io.github.zimbrel.qorvel.core.profile.PinAttempt.Wrong
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Fictive PINs only. */
class ProfilePinsTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val clock = SettableClock()

    /** Since the device started. */
    private var uptime: Duration = 30.minutes

    private val right = pin("4711")
    private val wrong = pin("0000")

    @AfterTest
    fun closeDriver() = driver.close()

    /** As the app just started: nothing in memory. */
    private fun pins() = ProfilePins(database, clock, { uptime }, StandardTestDispatcher(testScope.testScheduler))

    private fun pin(digits: String) = assertNotNull(Pin.of(digits))

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        listOf("parent", "child").forEach { insert(it) }
        set("parent", right)
        body()
    }

    private suspend fun set(id: String, pin: Pin) = store().run { assertEquals(ProfileChange.DONE, setPin(id, pins().secretOf(pin), PinPass("parent"))) }

    private fun clear(id: String) = store().clearPin(id, PinPass(id))

    private fun store() = ProfileStore(database, clock)

    private fun insert(id: String) {
        driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$id', '$id', 1, 1)", 0)
    }

    private fun stored(id: String): Pair<ByteArray?, ByteArray?> =
        database.profileQueries.selectPin(id) { hash, salt, _, _ -> hash to salt }.executeAsOne()

    /** Tries [times] wrong PINs as soon as each is taken; returns what the last one gave. */
    private suspend fun fail(times: Int): PinAttempt {
        var last: PinAttempt = NotSet
        repeat(times) {
            uptime += pins().waitLeft("parent")
            last = pins().attempt("parent", wrong)
        }
        return last
    }

    @Test
    fun fourToEightDigitsMakeAPin() {
        listOf("0000", "12345678").forEach { assertNotNull(Pin.of(it), it) }
        listOf("", "123", "123456789", "12a4", "12 4", "+123", "\u0661\u0662\u0663\u0664").forEach { assertNull(Pin.of(it), it) }
    }

    @Test
    fun onlyTheRightPinOpens() = test {
        assertEquals(Right(PinPass("parent")), pins().attempt("parent", right))
        assertEquals(Wrong(Duration.ZERO), pins().attempt("parent", wrong))
        // The right digits and one more are another PIN.
        assertEquals(Wrong(Duration.ZERO), pins().attempt("parent", pin("47110")))
    }

    @Test
    fun aProfileWithoutAPinSaysSo() = test {
        assertFalse(pins().isSet("child"))
        assertEquals(NotSet, pins().attempt("child", right))
        assertEquals(NotSet, pins().attempt("gone", right))
        assertEquals(Duration.ZERO, pins().waitLeft("gone"))
        assertTrue(pins().isSet("parent"))

        assertEquals(ProfileChange.DONE, clear("parent"))

        assertFalse(pins().isSet("parent"))
        assertEquals(NotSet, pins().attempt("parent", right))
        assertEquals(null to null, stored("parent"))
    }

    /** It would lock nothing any more. */
    @Test
    fun aChildsProfileKeepsItsPinUntilAnother() = test {
        val store = ProfileStore(database, clock, newId = { "small" })
        store.createChild("Small", pins().secretOf(wrong))
        assertEquals(Right(PinPass("small")), pins().attempt("small", wrong))

        assertEquals(ProfileChange.NEEDED, clear("small"))
        assertEquals(Right(PinPass("small")), pins().attempt("small", wrong))
        set("small", right)
        assertEquals(Right(PinPass("small")), pins().attempt("small", right))
        store.setRatingCap("parent", 12)
        assertEquals(ProfileChange.NEEDED, clear("parent"), "its cap would hold for good")
        store.setRatingCap("parent", null)
        assertEquals(ProfileChange.DONE, clear("parent"))
        assertFalse("0000" in pins().secretOf(wrong).toString())
    }

    /** Whoever could give another in its place would open what it locks. */
    @Test
    fun aPinIsCreatedWhereThereIsNoneAlone() = test {
        assertNull(pins().create("parent", wrong))
        assertEquals(Right(PinPass("parent")), pins().attempt("parent", right))

        val store = ProfileStore(database, clock)
        fun hasPin(id: String) = store.all().first { it.id == id }.hasPin
        assertEquals(listOf(true, false), listOf("parent", "child").map(::hasPin))
        assertNull(pins().create("child", wrong), "the other adult's comes first")
        assertEquals(PinPass("child"), pins().create("child", wrong, listOf(PinPass("parent"))))
        assertTrue(hasPin("child"))
        assertEquals(Right(PinPass("child")), pins().attempt("child", wrong))
        assertNull(pins().create("nobody", wrong, listOf(PinPass("parent"))))
    }

    /** Else a child would give an adult's profile the PIN it is then left with, and an adult one that is not its own. */
    @Test
    fun aFirstPinIsForTheProfileInUseAlone() = test {
        set("child", right)
        insert("other")
        assertEquals("child", store().current().id)
        assertNull(pins().create("other", wrong))

        val small = assertNotNull(ProfileStore(database, clock, newId = { "small" }).createChild("Small", pins().secretOf(wrong)))
        assertEquals(ProfileChange.DONE, store().use(small))
        assertNull(pins().create("other", wrong))
        assertFalse(store().all().first { it.id == "other" }.hasPin)
    }

    @Test
    fun twoProfilesWithTheSamePinHaveDifferentHashes() = test {
        set("child", right)

        val (parentHash, parentSalt) = stored("parent")
        val (childHash, childSalt) = stored("child")
        assertFalse(parentHash.contentEquals(childHash))
        assertFalse(parentSalt.contentEquals(childSalt))
        assertEquals(listOf(32, 16), listOf(parentHash?.size, parentSalt?.size))
        assertContentEquals(pbkdf2("4711".encodeToByteArray(), assertNotNull(parentSalt), 10_000), parentHash)
    }

    /** The same PIN given again takes another salt. */
    @Test
    fun aPinChangedReplacesTheOneBefore() = test {
        val before = stored("parent")
        clock.instant += 1.hours
        set("parent", right)
        assertFalse(before.second.contentEquals(stored("parent").second))

        set("parent", pin("123456"))

        assertEquals(Wrong(Duration.ZERO), pins().attempt("parent", right))
        assertEquals(Right(PinPass("parent")), pins().attempt("parent", pin("123456")))
        assertEquals(listOf((FIXED_INSTANT + 1.hours).toEpochMilliseconds(), 1L), database.profileQueries.selectAll().executeAsList().sortedByDescending { it.id }.map { it.updated_at })
    }

    @Test
    fun theWaitStartsAtTheFifthWrongTryAndGrowsUpToOneHour() = test {
        assertEquals(Wrong(Duration.ZERO), fail(4))
        assertEquals(Duration.ZERO, pins().waitLeft("parent"))

        val waits = List(8) { assertNotNull(fail(1) as? Wrong).wait }

        assertEquals(listOf(1, 2, 4, 8, 16, 32, 60, 60).map { it.minutes }, waits)
        // Far past it, nothing overflows.
        driver.execute(null, "UPDATE profile SET pin_failures = 5000000000 WHERE id = 'parent'", 0)
        assertEquals(Wrong(1.hours), fail(1))
    }

    @Test
    fun noPinIsLookedAtDuringTheWait() = test {
        fail(5)
        uptime += 59.seconds

        assertEquals(Waiting(1.seconds), pins().attempt("parent", right))
        assertEquals(Waiting(1.seconds), pins().attempt("parent", wrong))

        uptime += 1.seconds
        assertEquals(Right(PinPass("parent")), pins().attempt("parent", right))
    }

    @Test
    fun theRightPinForgetsTheWrongOnes() = test {
        fail(4)
        assertEquals(Right(PinPass("parent")), pins().attempt("parent", right))

        assertEquals(Wrong(Duration.ZERO), fail(4))
        assertEquals(Wrong(1.minutes), fail(1))
    }

    @Test
    fun theWaitIsOfItsProfileAlone() = test {
        set("child", right)
        fail(5)

        assertEquals(Duration.ZERO, pins().waitLeft("child"))
        assertEquals(Right(PinPass("child")), pins().attempt("child", right))
        assertEquals(1.minutes, pins().waitLeft("parent"))
    }

    @Test
    fun theClockOfTheDeviceChangesNothing() = test {
        fail(5)

        listOf(365.days, (-365).days).forEach { shift ->
            clock.instant = FIXED_INSTANT + shift
            assertEquals(1.minutes, pins().waitLeft("parent"))
            assertEquals(Waiting(1.minutes), pins().attempt("parent", right))
        }
    }

    /** Whatever time the device was off, the wait starts again with it. */
    @Test
    fun theWaitOutlivesARestartOfTheDevice() = test {
        fail(6)
        uptime = 20.seconds

        assertEquals(Waiting(100.seconds), pins().attempt("parent", right))
        uptime += 90.seconds
        assertEquals(10.seconds, pins().waitLeft("parent"))
        uptime += 10.seconds
        assertEquals(Right(PinPass("parent")), pins().attempt("parent", right))
    }

    /** A device on for weeks would otherwise keep its user out for as long. */
    @Test
    fun aRestartNeverMakesTheWaitLonger() = test {
        uptime = 40.days
        fail(5)
        uptime = 10.seconds
        assertEquals(50.seconds, pins().waitLeft("parent"))

        // First asked for long after the restart: that time has gone by.
        uptime = 40.days
        fail(1)
        uptime = 3.hours
        assertEquals(Duration.ZERO, pins().waitLeft("parent"))
    }

    @Test
    fun aWaitThatIsOverDoesNotComeBackWithARestart() = test {
        uptime = 40.days
        fail(5)
        uptime += 1.minutes
        assertEquals(Duration.ZERO, pins().waitLeft("parent"))
        uptime = 10.seconds

        assertEquals(Duration.ZERO, pins().waitLeft("parent"))
        // The wrong tries still count.
        assertEquals(Wrong(2.minutes), pins().attempt("parent", wrong))
    }

    /** Stopped while it hashes, or trying another PIN meanwhile, the app gives no free try. */
    @Test
    fun aTryIsCountedBeforeThePinIsLookedAt() = test {
        fail(4)
        val whileHashing = mutableListOf<Duration>()
        val pins = ProfilePins(database, clock, { uptime }, StandardTestDispatcher(testScheduler)) { password, salt, iterations ->
            val (failures, until) = database.profileQueries.selectPin("parent") { _, _, failures, until -> failures to until }.executeAsOne()
            assertEquals(5L, failures)
            whileHashing += assertNotNull(until).milliseconds - uptime
            pbkdf2(password, salt, iterations)
        }

        assertEquals(Right(PinPass("parent")), pins.attempt("parent", right))

        assertEquals(listOf(1.minutes), whileHashing)
        assertEquals(Duration.ZERO, pins.waitLeft("parent"))
    }

    /** The PIN changes while the one before is being looked at. */
    @Test
    fun aPinReplacedMeanwhileOpensNothing() = test {
        var changed = false
        val pins = ProfilePins(database, clock, { uptime }, StandardTestDispatcher(testScheduler)) { password, salt, iterations ->
            if (!changed) {
                changed = true
                database.profileQueries.setPin(byteArrayOf(1), byteArrayOf(2), 1L, "parent")
            }
            pbkdf2(password, salt, iterations)
        }

        assertEquals(Wrong(Duration.ZERO), pins.attempt("parent", right))
    }

    @Test
    fun aNewPinEndsTheWait() = test {
        fail(5)

        set("parent", pin("2468"))

        assertEquals(Duration.ZERO, pins().waitLeft("parent"))
        assertEquals(Wrong(Duration.ZERO), fail(4))
    }

    /** Neither the digits nor their hash, from which so few are soon found back. */
    @Test
    fun nothingPrintsThePin() = test {
        val (hash, salt) = stored("parent")
        val printed = listOf(right, pins(), pins().attempt("parent", right), pins().attempt("parent", wrong), ProfileStore(database, clock).current()) +
            database.profileQueries.selectAll().executeAsList()

        printed.map { it.toString() }.forEach { text ->
            assertFalse("4711" in text, text)
            listOf(hash, salt).forEach { assertFalse(it.contentToString() in text, text) }
        }
        assertEquals("Pin(hidden)", right.toString())
    }
}
