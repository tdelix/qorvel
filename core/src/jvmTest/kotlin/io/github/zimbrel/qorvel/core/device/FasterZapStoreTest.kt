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

/** Whether channels are changed faster on this device. */
class FasterZapStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun offUntilChosenThenKept() {
        assertFalse(FasterZapStore(settings).load())
        FasterZapStore(settings).save(true)
        assertTrue(FasterZapStore(settings).load())
        FasterZapStore(settings).save(false)
        assertFalse(FasterZapStore(settings).load())
    }

    @Test
    fun anUnreadableValueLeavesItOff() = listOf("", "on", "TRUE", "1").forEach { stored ->
        settings.put(FasterZapStore.SETTING_KEY, stored)
        assertFalse(FasterZapStore(settings).load(), stored)
    }
}
