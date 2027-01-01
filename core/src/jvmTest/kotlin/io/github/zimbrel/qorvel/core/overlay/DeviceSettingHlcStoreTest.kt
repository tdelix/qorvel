package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

class DeviceSettingHlcStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))
    private val build = FIXED_INSTANT - 30.days

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun issuedHlcIsStoredUnderItsKey() = runTest {
        val store = DeviceSettingHlcStore(settings, StandardTestDispatcher(testScheduler))
        val clock = HybridLogicalClock("device-a", FixedClock(FIXED_INSTANT), build, store)

        val issued = assertIs<HlcResult.Issued>(clock.now()).hlc

        assertEquals(issued.encode(), settings.get(DeviceSettingHlcStore.KEY))
        assertEquals("hlc_last", DeviceSettingHlcStore.KEY)
    }

    @Test
    fun restartWithAClockGoneBackStillIssuesAHigherHlc() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val before = HybridLogicalClock("device-a", FixedClock(FIXED_INSTANT), build, DeviceSettingHlcStore(settings, dispatcher))
        val last = List(3) { assertIs<HlcResult.Issued>(before.now()).hlc }.last()

        val afterRestart = HybridLogicalClock(
            "device-a",
            FixedClock(FIXED_INSTANT - 2.hours),
            build,
            DeviceSettingHlcStore(settings, dispatcher),
        )
        val next = assertIs<HlcResult.Issued>(afterRestart.now()).hlc

        assertTrue(next > last, "$next should follow $last")
    }

    @Test
    fun unreadableStoredValueFailsInsteadOfReadingAsAbsent() = runTest {
        settings.put(DeviceSettingHlcStore.KEY, "not an hlc")
        val store = DeviceSettingHlcStore(settings, StandardTestDispatcher(testScheduler))

        assertFailsWith<IllegalStateException> { store.load() }
    }
}
