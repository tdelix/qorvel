package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** When the app asks who watches, on this device. */
@OptIn(ExperimentalCoroutinesApi::class)
class WhoWatchesTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))
    private var now = 0.minutes
    private val isOn = MutableStateFlow<Boolean?>(null)
    private var profiles: suspend () -> Int = { 2 }
    private val seen = mutableListOf<Boolean?>()

    @AfterTest
    fun closeDriver() = driver.close()

    private fun TestScope.who(): WhoWatches {
        lateinit var who: WhoWatches
        who = WhoWatches(backgroundScope, { now }, isOn, { profiles() }) { seen += who.isAsked.value }
        return who
    }

    @Test
    fun itIsOffUntilItIsChosenAndForWhatIsNoAnswer() {
        val store = WhoWatchesStore(settings)
        assertFalse(store.load())
        store.save(true)
        assertTrue(store.load())
        store.save(false)
        assertFalse(store.load())
        listOf("", "off", "true", "1").forEach {
            settings.put(WhoWatchesStore.SETTING_KEY, it)
            assertFalse(store.load(), it)
        }
    }

    /** Whatever the option says until it is read, nothing is told. */
    @Test
    fun itIsAskedFromTwoProfilesOnceTheOptionIsRead() = runTest {
        val read = CompletableDeferred<Int>()
        profiles = { read.await().also { isOn.value = true } }
        val who = who()
        who.ask()
        runCurrent()
        assertEquals(null, who.isAsked.value)
        read.complete(2)
        runCurrent()
        assertEquals(true, who.isAsked.value)
        who.answered()
        assertEquals(listOf(null, true, false), seen)

        profiles = { 1 }
        who.ask()
        runCurrent()
        assertEquals(false, who.isAsked.value, "a single profile")
    }

    /** Off, the screens are not taken away for it, not even for an instant. */
    @Test
    fun offItIsNeverAskedNorWaitedFor() = runTest {
        isOn.value = false
        val who = who()
        who.ask()
        assertEquals(false, who.isAsked.value)
        who.left()
        now += 6.minutes
        who.back()
        who.opened()
        assertEquals(setOf<Boolean?>(false), seen.toSet())
    }

    @Test
    fun aDatabaseThatDoesNotOpenAsksNothing() = runTest {
        profiles = { error("broken") }
        val who = who()
        who.ask()
        runCurrent()
        assertEquals(false, who.isAsked.value)
    }

    @Test
    fun itIsAskedAgainAfterFiveMinutesAway() = runTest {
        isOn.value = true
        val who = who()
        fun awayFor(minutes: Int, canAsk: Boolean = true): Boolean? {
            who.left()
            now += minutes.minutes
            who.back(canAsk)
            runCurrent()
            return who.isAsked.value
        }
        who.ask()
        runCurrent()
        assertEquals(true, awayFor(1), "not answered by an absence")
        who.answered()
        assertEquals(false, awayFor(4))
        assertEquals(false, awayFor(6, canAsk = false))
        assertEquals(false, awayFor(1, canAsk = false), "put off, not forgotten")
        who.askIfDue()
        runCurrent()
        assertEquals(true, who.isAsked.value, "once it may be")
        who.answered()
        who.askIfDue()
        runCurrent()
        assertEquals(false, who.isAsked.value, "once")
        assertEquals(false, awayFor(6, canAsk = false))
        assertEquals(true, awayFor(1), "at the next return too")
        who.answered()
        assertEquals(true, awayFor(5))
        who.answered()
        who.opened()
        runCurrent()
        assertEquals(true, who.isAsked.value, "opened again in the same process")
    }

    /** That of the child who watched was deleted elsewhere: whatever the option says, and with a single one left. */
    @Test
    fun itIsAskedWhileNoProfileIsInUse() = runTest {
        var isNobody = true
        profiles = { 1 }
        val who = WhoWatches(backgroundScope, { now }, isOn, { profiles() }, { isNobody })
        for (option in listOf(null, false)) {
            isOn.value = option
            who.ask()
            runCurrent()
            assertEquals(true, who.isAsked.value, "$option")
            who.answered()
        }
        isNobody = false
        who.ask()
        assertEquals(false, who.isAsked.value)
        who.lost()
        assertEquals(true, who.isAsked.value, "at once")
    }
}
