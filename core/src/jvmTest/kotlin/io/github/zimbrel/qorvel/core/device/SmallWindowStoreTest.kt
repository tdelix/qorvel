package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Whether playback goes on in a small window, on this device. */
class SmallWindowStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun onUntilItIsTurnedOffThenTheChoiceIsKept() {
        assertTrue(SmallWindowStore(settings).load())
        SmallWindowStore(settings).save(false)
        assertFalse(SmallWindowStore(settings).load())
        SmallWindowStore(settings).save(true)
        assertTrue(SmallWindowStore(settings).load())
    }

    @Test
    fun anUnreadableValueLeavesItOn() {
        listOf("", "maybe", "0", "off").forEach { stored ->
            settings.put(SmallWindowStore.SETTING_KEY, stored)
            assertTrue(SmallWindowStore(settings).load(), stored)
        }
    }
}
