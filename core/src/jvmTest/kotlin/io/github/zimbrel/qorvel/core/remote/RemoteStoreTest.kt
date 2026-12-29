package io.github.zimbrel.qorvel.core.remote

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class RemoteStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))
    private val store = RemoteStore(settings)

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun theMappingIsReadAsItWasStored() {
        assertNull(store.mapping())
        val red = KeyBinding(RemoteContext.LIVE, 183, Gesture.LONG)
        val mapping = RemoteMapping().with(red, RemoteAction.LAST_CHANNEL).withGlobal(KeyPress(999, Gesture.SHORT), RemoteAction.GUIDE)
        store.save(mapping)
        val read = assertIs<MappingImport.Accepted>(store.mapping()).mapping
        assertEquals(mapping.overrides to mapping.global, read.overrides to read.global)

        store.save(mapping.with(red, null).withGlobal(KeyPress(999, Gesture.SHORT), null))
        val emptied = assertIs<MappingImport.Accepted>(store.mapping()).mapping
        assertEquals(emptyMap<KeyBinding, RemoteAction>() to emptyMap<KeyPress, RemoteAction>(), emptied.overrides to emptied.global)
    }

    @Test
    fun theDelayStaysWithinItsBounds() {
        assertEquals(300, store.doublePressMillis())
        store.saveDoublePress(500)
        assertEquals(500, store.doublePressMillis())
        store.saveDoublePress(5_000)
        assertEquals("600", settings.get(RemoteStore.DOUBLE_PRESS_KEY))
        for ((kept, read) in listOf("50" to 200L, "9999" to 600L, "soon" to 300L, "" to 300L)) {
            settings.put(RemoteStore.DOUBLE_PRESS_KEY, kept)
            assertEquals(read, store.doublePressMillis(), kept)
        }
    }
}
