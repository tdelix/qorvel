package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.GuideSearch
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.search.SearchQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.fail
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

    /** The same title search as the app's, as plain SQL: [inTransaction] reads it as the app does, through a transaction, or without one. */
    private fun titles(inTransaction: Boolean): Duration {
        fun read() = driver.executeQuery(
            null,
            "SELECT p.id FROM programme_fts f JOIN programme p ON p.id = f.docid WHERE f.titles MATCH 'film*' LIMIT 10",
            { cursor -> var count = 0L; while (cursor.next().value) count++; QueryResult.Value(count) },
            0,
        ).value
        return measureTime { if (inTransaction) createDatabase(driver).programmeQueries.transaction { read() } else read() }
    }

    /** Reads with [read] all along an import, the whole of it; returns the times of the reads, and that of each batch and of the swap. */
    private suspend fun duringAnImport(label: String, firstStaged: Long, read: suspend () -> Duration): String = coroutineScope {
        val database = createDatabase(driver)
        val batchTimes = ArrayList<Duration>()
        val imported = java.util.concurrent.atomic.AtomicBoolean(false)
        val readTimes = ArrayList<Duration>()
        var swapTime = Duration.ZERO
        val writer = async(Dispatchers.IO) {
            var id = firstStaged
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
            // The swap: the new channels become those of the guide, the former ones nobody's, and every match is written again.
            swapTime = measureTime {
                database.transaction {
                    database.epgChannelQueries.changeOwner("old", "g")
                    database.epgChannelQueries.changeOwner("g", "c")
                    driver.execute(null, "DELETE FROM epg_match WHERE source_id = 's'", 0)
                    driver.execute(
                        null,
                        "INSERT INTO epg_match (source_id, channel_key, epg_source_id, xmltv_id, method, score) WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $MATCHES) " +
                            "SELECT 's', i, 'g', i || '.fr', 'TVG_ID', 100 FROM n",
                        0,
                    )
                }
            }
            imported.set(true)
        }
        val reader = async(Dispatchers.IO) {
            while (!imported.get() && isActive) readTimes += read()
        }
        writer.await()
        reader.await()
        "$label: while $IMPORTED programmes are imported (batches ${summary(batchTimes)}, swap $swapTime), reads ${if (readTimes.isEmpty()) "none" else summary(readTimes)}"
    }

    /** What the swap of an import did, undone for the next one: the channels of the guide are again its own, those of the next are again staged. */
    private fun putTheChannelsBack() {
        val database = createDatabase(driver)
        database.transaction {
            database.epgChannelQueries.changeOwner("c", "g")
            database.epgChannelQueries.changeOwner("g", "old")
        }
    }

    @Test
    fun aSearchWhileTheGuideIsImported() = runBlocking {
        // The test is cut at two minutes with the stack of its own thread alone: this tells what every thread waits for, once, at one minute.
        val watchdog = Thread {
            try {
                Thread.sleep(60_000)
                Thread.getAllStackTraces().forEach { (thread, stack) -> Log.w(TAG, "STACK ${thread.name}\n" + stack.joinToString("\n") { "  at $it" }) }
            } catch (_: InterruptedException) {
            }
        }.apply { isDaemon = true; start() }
        val database = createDatabase(driver)
        val search = GuideSearch(database, Clock.System, Dispatchers.IO)
        val query = SearchQuery.of("film")!!
        suspend fun read() = measureTimedValue { search.programmes("p", query, "fr", 10) }.duration

        repeat(5) { read() }
        val lines = mutableListOf("search alone: ${summary(List(40) { read() })}")
        repeat(5) { titles(true) }
        lines += "titles alone, in a transaction: ${summary(List(40) { titles(true) })}"
        lines += "titles alone, outside: ${summary(List(40) { titles(false) })}"
        lines.forEach { Log.i(TAG, it) }
        lines += duringAnImport("app search (in a transaction)", FIRST_STAGED) { read() }.also { Log.i(TAG, it) }
        putTheChannelsBack()
        lines += duringAnImport("titles in a transaction", FIRST_STAGED + 100_000) { titles(true) }.also { Log.i(TAG, it) }
        putTheChannelsBack()
        lines += duringAnImport("titles outside any", FIRST_STAGED + 200_000) { titles(false) }.also { Log.i(TAG, it) }
        // A measure branch, not a test: the figures are in the report of the failure, which the run keeps.
        fail("MEASURES (" + android.os.Build.VERSION.SDK_INT + ")\n" + lines.joinToString("\n"))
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
