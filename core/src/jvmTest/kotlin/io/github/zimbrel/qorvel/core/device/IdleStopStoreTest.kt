package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** After how long playback stops with nobody at the remote, on this device. */
class IdleStopStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun offUntilADelayIsChosenThenTheDelayIsKept() {
        assertNull(IdleStopStore(settings).load())
        IdleStopStore.HOURS.forEach {
            IdleStopStore(settings).save(it)
            assertEquals(it, IdleStopStore(settings).load())
        }
        IdleStopStore(settings).save(null)
        assertNull(IdleStopStore(settings).load())
    }

    @Test
    fun aDelayThatIsNotOfferedLeavesItOff() {
        listOf("", "soon", "2.5", "0", "-1", "5", "24").forEach { stored ->
            settings.put(IdleStopStore.SETTING_KEY, stored)
            assertNull(IdleStopStore(settings).load(), stored)
        }
        IdleStopStore(settings).save(9)
        assertNull(IdleStopStore(settings).load())
    }
}
