package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.GuideWindows
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.measureTimedValue

/** How long a window of the guide takes to read on the system SQLite, in a guide of a thousand channels over a week. */
@RunWith(AndroidJUnit4::class)
class GuideWindowsInstrumentedTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var driver: SqlDriver

    @Before
    fun fillGuide() {
        context.deleteDatabase(DB_NAME)
        driver = DriverFactory(context, DB_NAME).createDriver()
        fun run(sql: String) = driver.execute(null, sql, 0)
        fun numbers(count: Int) = "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < ${count - 1})"
        run("INSERT INTO source (id, type, name, created_at, updated_at) VALUES ('s', 'XTREAM', 'Fictive', 1, 1)")
        run("INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at) VALUES ('g', x'00', 1, 1, 1)")
        run("INSERT INTO epg_channel (id, epg_source_id, xmltv_id, display_names) ${numbers(CHANNELS)} SELECT i, 'g', i || '.fr', 'Channel ' || i FROM n")
        run("INSERT INTO epg_match (source_id, channel_key, epg_source_id, xmltv_id, method, score) ${numbers(CHANNELS)} SELECT 's', i, 'g', i || '.fr', 'TVG_ID', 100 FROM n")
        run(
            "INSERT INTO programme (id, epg_channel_id, start, stop) ${numbers(CHANNELS * HOURS)} " +
                "SELECT i, i / $HOURS, (i % $HOURS) * $HOUR_MS, (i % $HOURS + 1) * $HOUR_MS FROM n",
        )
        run("INSERT INTO programme_text (programme_id, lang, title, description) SELECT id, 'fr', 'Programme ' || id, '$DESCRIPTION' FROM programme")
    }

    @After
    fun closeDatabase() {
        driver.close()
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun aWindowIsReadWithinItsBudget() = runBlocking {
        val windows = GuideWindows(createDatabase(driver), Clock.System, Dispatchers.IO)
        suspend fun read(round: Int): GuideRows {
            val first = round * LINES % (CHANNELS - LINES)
            val from = Instant.fromEpochMilliseconds(0) + (1 + round * 7 % (HOURS - 8)).hours
            return windows.follow(flowOf(GuideWindow((first until first + LINES).map { Channel("s", "$it") }, from, from + 3.hours)), "fr").first()
        }
        // The first ones pay for the statements to be prepared and the code to be compiled.
        repeat(WARM_UP) { read(it) }

        val taken = (WARM_UP until WARM_UP + ROUNDS).map { round ->
            measureTimedValue { read(round) }.also { (read, _) -> assertEquals(List(LINES) { 5 }, read.rows.map { it.size }) }.duration
        }.sorted()

        Log.i("QorvelBench", "guide window: median ${taken[ROUNDS / 2]}, longest ${taken.last()}")
        assertTrue("$taken", taken[ROUNDS / 2] < BUDGET)
    }

    private companion object {
        const val DB_NAME = "guide-windows-test.db"
        const val CHANNELS = 1_000
        const val HOURS = 7 * 24
        const val HOUR_MS = 3_600_000L
        const val LINES = 9
        const val WARM_UP = 100
        const val ROUNDS = 50
        val DESCRIPTION = "Fictive description. ".repeat(10)

        /** 30 ms on a box, whose processor is taken for three times slower than that of the emulator. */
        val BUDGET = 10.milliseconds
    }
}
