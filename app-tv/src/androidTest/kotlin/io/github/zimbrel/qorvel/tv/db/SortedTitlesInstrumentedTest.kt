package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.TitleFacts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.measureTime
import kotlin.time.measureTimedValue

/** Twenty thousand movies in one category, opened by each sort on the system SQLite; by name is how it opened before there were others. */
@RunWith(AndroidJUnit4::class)
class SortedTitlesInstrumentedTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var driver: SqlDriver

    @Before
    fun open() {
        context.deleteDatabase(DB_NAME)
        driver = DriverFactory(context, DB_NAME).createDriver()
        driver.execute(null, "INSERT INTO source (id, type, name, created_at, updated_at) VALUES ('s', 'XTREAM', 'Fictive', 1, 1)", 0)
    }

    @After
    fun closeDatabase() {
        driver.close()
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun eachSortGivesTheFirstOnesThenAllOfThem() = runBlocking<Unit> {
        val io = Dispatchers.IO
        val now = Clock.System.now()
        val store = MovieStore(createDatabase(driver), CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), Clock.System, io)
        val written = measureTime {
            store.write("s", listOf(ReadCategory("c", "Fictive", 0)), (0 until MOVIES).asFlow().map {
                val facts = TitleFacts(now - (it * 31 % 2_000).days, (1930 + it % 90).takeIf { _ -> it % 3 != 0 }, (it % 90 / 10.0 + 1).takeIf { _ -> it % 2 == 0 })
                ReadMovie("$it", "Film ${it * 7919 % MOVIES}", "c", null, "mkv", facts)
            })
        }
        Log.i("QorvelBench", "$MOVIES movies written in $written, in a file of ${pages()} pages")
        for (order in TitleOrder.entries) for (isReversed in if (order.hasTwoWays) listOf(false, true) else listOf(false)) {
            val sort = TitleSort(order, isReversed)
            val first = List(4) { measureTimedValue { store.movies("s", "c", limit = FIRST, sort = sort).movies } }
            val whole = measureTimedValue { store.movies("s", "c", sort = sort).movies }
            assertEquals(MOVIES, whole.value.size)
            assertEquals(whole.value.take(FIRST), first.last().value)
            Log.i("QorvelBench", "$MOVIES movies by $order${if (isReversed) " the other way" else ""}: the first $FIRST in ${first.map { it.duration }}, all in ${whole.duration}")
        }
        // As the migration leaves those of before.
        driver.execute(null, "UPDATE movie SET sort_name = NULL", 0)
        for (order in listOf(TitleOrder.NAME, TitleOrder.ADDED)) {
            val first = List(4) { measureTimedValue { store.movies("s", "c", limit = FIRST, sort = TitleSort(order)).movies } }
            assertEquals(FIRST, first.last().value.size)
            Log.i("QorvelBench", "$MOVIES movies by $order, none with its sort name yet: the first $FIRST in ${first.map { it.duration }}")
        }
    }

    private fun pages(): Long? = driver.executeQuery(null, "PRAGMA page_count", { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) }, 0).value

    private companion object {
        const val DB_NAME = "sorted-titles-test.db"
        const val MOVIES = 20_000
        const val FIRST = 60
    }
}
