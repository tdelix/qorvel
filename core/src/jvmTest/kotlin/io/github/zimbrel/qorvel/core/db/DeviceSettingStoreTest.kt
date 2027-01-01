package io.github.zimbrel.qorvel.core.db

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DeviceSettingStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val store = DeviceSettingStore(database, FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun keyNeverWrittenReadsNull() {
        assertNull(store.get("render_level"))
    }

    @Test
    fun secondWriteReplacesTheValueWithoutDuplicate() {
        store.put("render_level", "light")
        store.put("render_level", "rich")

        assertEquals("rich", store.get("render_level"))
        assertEquals(1L, database.deviceSettingQueries.count().executeAsOne())
    }

    @Test
    fun writeStampsUpdatedAtInUtcMillis() {
        store.put("render_level", "standard")

        val row = database.deviceSettingQueries.selectByKey("render_level").executeAsOne()
        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), row.updated_at)
    }
}
