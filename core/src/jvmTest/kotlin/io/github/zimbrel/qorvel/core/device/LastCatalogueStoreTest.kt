package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The movies or the series, whichever this device showed last. */
class LastCatalogueStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun theMoviesUntilTheSeriesAreChosenThenTheLastOnesChosen() {
        assertEquals(TitleKind.MOVIES, LastCatalogueStore(settings).load())
        LastCatalogueStore(settings).save(TitleKind.SERIES)
        assertEquals(TitleKind.SERIES, LastCatalogueStore(settings).load())
        LastCatalogueStore(settings).save(TitleKind.MOVIES)
        assertEquals(TitleKind.MOVIES, LastCatalogueStore(settings).load())
    }

    @Test
    fun anUnreadableValueLeadsToTheMovies() {
        listOf("", "SERIES ", "1").forEach { stored ->
            settings.put(LastCatalogueStore.SETTING_KEY, stored)
            assertEquals(TitleKind.MOVIES, LastCatalogueStore(settings).load(), stored)
        }
    }
}
