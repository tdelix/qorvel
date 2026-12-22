package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The margins of this device. */
class ScreenMarginStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun noneUntilOneIsChosenThenItIsKept() {
        assertEquals(0, ScreenMarginStore(settings).load())
        (0..5).forEach {
            ScreenMarginStore(settings).save(it)
            assertEquals(it, ScreenMarginStore(settings).load())
        }
    }

    @Test
    fun whatIsNoMarginLeavesTheScreensAsTheyCanBeUsed() {
        mapOf("" to 0, "wide" to 0, "2.5" to 0, "-3" to 0, "40" to 5).forEach { (stored, percent) ->
            settings.put(ScreenMarginStore.SETTING_KEY, stored)
            assertEquals(percent, ScreenMarginStore(settings).load(), stored)
        }
        ScreenMarginStore(settings).save(12)
        assertEquals(5, ScreenMarginStore(settings).load())
    }
}
