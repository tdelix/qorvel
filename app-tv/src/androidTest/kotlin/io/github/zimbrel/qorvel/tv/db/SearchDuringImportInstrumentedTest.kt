package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.GuideSearch
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.search.SearchQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.measureTime
import kotlin.time.measureTimedValue

/**
 * What a search of the guide waits while the guide is imported, on the system SQLite of API 24. The search reads in a transaction, which
 * Android opens in IMMEDIATE mode, as it does for an import batch: the two take the same lock. Measures only: times in the log, `QorvelBench`.
 */
@RunWith(AndroidJUnit4::class)
class SearchDuringImportInstrumentedTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var driver: SqlDriver

    @Before
    fun fillGuide() {
        context.deleteDatabase(DB_NAME)
        driver = DriverFactory(context, DB_NAME).createDriver()
        fun run(sql: String) = driver.execute(null, sql, 0)
        fun numbers(count: Int) = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $count)"
        run("INSERT INTO source (id, type, name, created_at, updated_at) VALUES ('s', 'XTREAM', 'Fictive', 1, 1)")
        run("INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at) VALUES ('g', x'00', 1, 1, 1)")
        run("INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at) VALUES ('c', x'00', 1, 1, 1)")
        run("INSERT INTO epg_channel (id, epg_source_id, xmltv_id, display_names) ${numbers(CHANNELS)} SELECT i, 'g', i || '.fr', 'Channel ' || i FROM n")
        run("INSERT INTO epg_channel (id, epg_source_id, xmltv_id, display_names) ${numbers(CHANNELS)} SELECT 100000 + i, 'c', i || '.fr', 'Channel ' || i FROM n")
        run("INSERT INTO programme (id, epg_channel_id, start, stop) ${numbers(PROGRAMMES)} SELECT i, 1 + i % $CHANNELS, i * 3600000, (i + 1) * 3600000 FROM n")
        run("INSERT INTO programme_text (programme_id, lang, title, description) SELECT id, 'fr', 'Film ' || id, 'Description' FROM programme")
        run("INSERT INTO programme_fts (docid, titles) SELECT id, 'film ' || id FROM programme")
    }

    @After
    fun closeDatabase() {
        driver.close()
        context.deleteDatabase(DB_NAME)
    }

    private fun summary(times: List<Duration>): String {
        val sorted = times.sorted()
        return "n=${sorted.size} median ${sorted[sorted.size / 2]} p95 ${sorted[(sorted.size * 95 / 100).coerceAtMost(sorted.size - 1)]} longest ${sorted.last()}"
    }

    @Test
    fun aSearchWhileTheGuideIsImported() = runBlocking {
        val database = createDatabase(driver)
        val search = GuideSearch(database, Clock.System, Dispatchers.IO)
        val query = SearchQuery.of("film")!!
        suspend fun read() = measureTimedValue { search.programmes("p", query, "fr", 10) }.duration

        repeat(5) { read() }
        val alone = List(40) { read() }
        Log.i(TAG, "search alone: ${summary(alone)}")

        // The import: batches of BATCH programmes, each with its texts and its titles, one transaction each as GuideContentStore writes them.
        val batchTimes = ArrayList<Duration>()
        var imported = false
        val readTimes = ArrayList<Duration>()
        coroutineScope {
            val writer = async(Dispatchers.IO) {
                var id = FIRST_STAGED
                val total = measureTime {
                    repeat(IMPORTED / BATCH) {
                        batchTimes += measureTime {
                            database.transaction {
                                val first = id
                                repeat(BATCH) {
                                    database.programmeQueries.insert(id, 100_000L + 1 + id % CHANNELS, id * 3_600_000L, (id + 1) * 3_600_000L, null, null)
                                    database.programmeQueries.insertText(id, "fr", "Film $id", null, "Description")
                                    id++
                                }
                                database.programmeFtsQueries.insertLines(first - 1, (first until id).joinToString("") { "film $it\n" })
                            }
                        }
                    }
                }
                // The swap: the new channels become those of the guide, the former ones nobody's.
                val swap = measureTime {
                    database.transaction {
                        database.epgChannelQueries.changeOwner("old", "g")
                        database.epgChannelQueries.changeOwner("g", "c")
                        // The matches of every channel of the source are written again in the same transaction.
                        driver.execute(null, "DELETE FROM epg_match WHERE source_id = 's'", 0)
                        driver.execute(
                            null,
                            "INSERT INTO epg_match (source_id, channel_key, epg_source_id, xmltv_id, method, score) WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $MATCHES) " +
                                "SELECT 's', i, 'g', i || '.fr', 'TVG_ID', 100 FROM n",
                            0,
                        )
                    }
                }
                imported = true
                Log.i(TAG, "import: $IMPORTED programmes in ${total}, batches ${summary(batchTimes)}, swap $swap")
            }
            val reader = async(Dispatchers.IO) {
                while (!imported) readTimes += read()
            }
            writer.await()
            reader.await()
        }
        Log.i(TAG, "search while the guide is imported: ${summary(readTimes)}")
        assertTrue("a search waited more than 30 s: ${readTimes.max()}", readTimes.max() < Duration.parse("30s"))
        withContext(Dispatchers.IO) { Unit }
    }

    private companion object {
        const val DB_NAME = "search-during-import-test.db"
        const val TAG = "QorvelBench"
        const val CHANNELS = 500
        const val PROGRAMMES = 30_000
        const val IMPORTED = 30_000
        const val BATCH = 100
        const val MATCHES = 5_000
        const val FIRST_STAGED = 1_000_000L
    }
}
