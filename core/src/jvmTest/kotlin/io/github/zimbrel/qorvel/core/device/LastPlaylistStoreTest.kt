package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class LastPlaylistStoreTest {

    private val driver = inMemoryDriver()
    private val store = LastPlaylistStore(DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT)))

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun eachProfileHasItsOwnUntilItIsForgotten() = runTest {
        assertEquals(null, store.follow("p1").first())
        store.save("p1", "evening")
        store.save("p1", "sport")
        store.save("p2", "cartoons")
        assertEquals(listOf("sport", "cartoons"), listOf("p1", "p2").map { store.follow(it).first() })
        store.clear("p1")
        assertEquals(listOf(null, "cartoons"), listOf("p1", "p2").map { store.follow(it).first() })
    }
}
