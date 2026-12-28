package io.github.zimbrel.qorvel.core.movies

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class TitleSortStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))
    private val store = TitleSortStore(settings)

    @AfterTest
    fun closeDriver() = driver.close()

    private suspend fun kept() = listOf("p1", "p2").flatMap { profile -> TitleKind.entries.map { store.follow(profile, it).first() } }

    @Test
    fun eachProfileHasItsOwnForTheMoviesAndForTheSeriesUntilItIsForgotten() = runTest {
        assertEquals(listOf<TitleSort?>(null, null, null, null), kept())
        val byYear = TitleSort(TitleOrder.YEAR, isReversed = true)
        val byRating = TitleSort(TitleOrder.RATING)
        store.save("p1", TitleKind.MOVIES, TitleSort.BY_NAME)
        store.save("p1", TitleKind.MOVIES, byYear)
        store.save("p1", TitleKind.SERIES, byRating)
        store.save("p2", TitleKind.SERIES, TitleSort.BY_NAME)
        assertEquals(listOf(byYear, byRating, null, TitleSort.BY_NAME), kept())
        store.clear("p1")
        assertEquals(listOf(null, null, null, TitleSort.BY_NAME), kept())
    }

    /** One that a later version wrote, say. */
    @Test
    fun oneThatCannotBeReadIsNone() = runTest {
        store.save("p1", TitleKind.MOVIES, TitleSort.BY_NAME)
        settings.put("movies_sort:p1", "popularity")
        assertEquals(null, store.follow("p1", TitleKind.MOVIES).first())
    }
}
