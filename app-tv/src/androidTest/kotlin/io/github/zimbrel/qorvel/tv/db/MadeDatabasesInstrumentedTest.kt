package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.EpisodeResumeStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadSeries
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Databases the app of two versions filled, opened by this one. */
@RunWith(AndroidJUnit4::class)
class MadeDatabasesInstrumentedTest {
    private val testContext: Context = InstrumentationRegistry.getInstrumentation().context
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theOneOf0016() = carriedOver("made-0016.bin")

    @Test
    fun theOneOfTheMorning() = carriedOver("made-matin.bin")

    private fun carriedOver(asset: String) = runBlocking {
        val name = "carried-over.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        testContext.assets.open(asset).use { input -> file.outputStream().use { input.copyTo(it) } }
        val before = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { assertEquals(32, it.version); rows(it) }
        for (table in listOf("source", "channel", "movie", "movie_resume", "profile", "programme", "history", "overlay_set")) assertTrue("$table: ${before.keys}", before.getValue(table).isNotEmpty())

        val start = TimeSource.Monotonic.markNow()
        val driver = DriverFactory(context, name).createDriver()
        val db = createDatabase(driver)
        val sourceId = db.sourceQueries.selectAll().executeAsList().single().id
        Log.i("QorvelSqlite", "$asset: carried over in ${start.elapsedNow()}, ${before.values.sumOf { it.size }} rows of ${before.size} tables")
        val profiles = db.profileQueries.selectAll().executeAsList().map { it.id }
        assertEquals(2, profiles.size)

        val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), Dispatchers.IO)
        assertEquals(1500, MovieStore(db, vault, Clock.System, Dispatchers.IO).movies(sourceId, "21").movies.size)
        val series = SeriesStore(db, vault, Clock.System, Dispatchers.IO)
        assertEquals(MoviesHeld.Nothing, series.held(sourceId))
        series.write(sourceId, listOf(ReadCategory("31", "Policiers", 0)), listOf(ReadSeries("3001", "Alpha", "31", null)).asFlow())
        val episode = EpisodeEntry("4001", 1, 1, "Le premier", null, "mkv")
        assertEquals(listOf(episode), series.readEpisodes(sourceId, "3001") { listOf(episode) }?.episodes)
        val resumes = EpisodeResumeStore(db, Clock.System, Dispatchers.IO)
        profiles.forEach { resumes.write(it, sourceId, "3001", "4001", 5.minutes.inWholeMilliseconds, null) }
        driver.close()

        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { after ->
            assertEquals(33, after.version)
            assertEquals("ok", after.rawQuery("PRAGMA integrity_check", null).use { it.moveToFirst(); it.getString(0) })
            assertEquals(0, after.rawQuery("PRAGMA foreign_key_check", null).use { it.count })
            val now = rows(after)
            for ((table, held) in before) if (table != "device_setting") assertEquals(table, held, now.getValue(table))
            // When the series were read is one more setting, and no other changed.
            assertEquals(emptySet<String>(), before.getValue("device_setting").toSet() - now.getValue("device_setting").toSet())
            assertEquals(2, now.getValue("episode_resume").size)
        }
        context.deleteDatabase(name)
        Unit
    }

    /** Every row of every table, as SQL writes it. */
    private fun rows(db: SQLiteDatabase): Map<String, List<String>> {
        val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '%fts%' AND name NOT LIKE 'sqlite_%'", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        return tables.associateWith { table ->
            val columns = db.rawQuery("PRAGMA table_info(\"$table\")", null).use { c -> buildList { while (c.moveToNext()) add("quote(\"${c.getString(1)}\")") } }
            db.rawQuery("SELECT ${columns.joinToString(" || ',' || ")} FROM \"$table\"", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.sorted()
        }
    }
}
