package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What reads a channel, on this device. */
class EngineChoiceStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val settings = DeviceSettingStore(database, FixedClock(FIXED_INSTANT))
    private val store = EngineChoiceStore(settings)

    private val best = Channel("s", "1")
    private val second = Channel("s", "1/HD%")
    private val other = Channel("s", "2")
    private val elsewhere = Channel("s2", "1")

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun aChoiceIsThatOfItsLineAlone() {
        assertEquals(emptyMap(), store.all())
        store.save(listOf(best, second), EngineChoice.LIBVLC)
        store.save(listOf(elsewhere), EngineChoice.MEDIA3)
        val all = store.all()
        assertEquals(mapOf(best to EngineChoice.LIBVLC, second to EngineChoice.LIBVLC, elsewhere to EngineChoice.MEDIA3), all)
        assertEquals(EngineChoice.AUTOMATIC, all.ofLine(listOf(other)))
    }

    /** The first quality of a line is not the same for every level of the device, nor in every profile. */
    @Test
    fun aLineKeepsItsChoiceWhicheverQualityStandsForIt() {
        store.save(listOf(best, second), EngineChoice.LIBVLC)
        val joined = Channel("s", "1-4K")
        listOf(listOf(second, best), listOf(second), listOf(joined, best)).forEach { assertEquals(EngineChoice.LIBVLC, store.all().ofLine(it), "$it") }
    }

    @Test
    fun automaticLeavesNothingBehind() {
        val before = database.deviceSettingQueries.count().executeAsOne()
        store.save(listOf(best, second), EngineChoice.MEDIA3)
        store.save(listOf(best, second), EngineChoice.AUTOMATIC)
        assertEquals(emptyMap(), store.all())
        assertEquals(before, database.deviceSettingQueries.count().executeAsOne())
    }

    @Test
    fun whatCannotBeReadIsAutomatic() {
        settings.put("engine.${best.encode()}", "vlc")
        settings.put("engine.${other.encode()}", "")
        settings.put("engine.nothing", "libvlc")
        settings.put("engines", "libvlc")
        assertEquals(emptyMap(), store.all())
    }

    @Test
    fun theChoicesOfASourceGoWithIt() {
        val sources = SourceStore(database, FixedClock(FIXED_INSTANT))
        val (gone, kept) = List(2) { sources.add(SourceType.M3U, "Source $it", SourceAddress("example.invalid")) }
        store.save(listOf(Channel(gone, "1"), Channel(gone, "2/a")), EngineChoice.LIBVLC)
        store.save(listOf(Channel(kept, "1")), EngineChoice.LIBVLC)
        settings.put("render_level", "low")
        sources.delete(gone)
        assertEquals(setOf(Channel(kept, "1")), store.all().keys)
        assertEquals("low", settings.get("render_level"))
    }
}
