package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import app.cash.sqldelight.db.QueryResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.KeptRows
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Replays the schema history on the system SQLite of API 24 (3.9). The schemas SQLDelight keeps
 * for each version (`core/src/commonMain/sqldelight/databases/N.db`) are packaged as assets of the
 * test APK: each older one is opened as a database created by that version and migrated to the
 * current one by the production driver.
 */
@RunWith(AndroidJUnit4::class)
class MigrationsInstrumentedTest {

    // Assets live in the test APK; databases belong to the app under test.
    private val testContext: Context = InstrumentationRegistry.getInstrumentation().context
    private val appContext: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val created = mutableListOf<String>()

    @After
    fun deleteDatabases() {
        created.forEach { appContext.deleteDatabase(it) }
    }

    @Test
    fun aSchemaFileIsKeptForEveryVersion() {
        val versions = testContext.assets.list("").orEmpty()
            .mapNotNull { SCHEMA_FILE.matchEntire(it)?.groupValues?.get(1)?.toLong() }
            .sorted()
        assertEquals((1L..QorvelDatabase.Schema.version).toList(), versions)
    }

    @Test
    fun currentSchemaFileMatchesTheSchemaCreatedOnTheDevice() {
        val kept = copySchema(QorvelDatabase.Schema.version)
        assertEquals(freshSchema(), readSchema(kept))
    }

    @Test
    fun everyOlderVersionMigratesToTheCurrentSchema() {
        val expected = freshSchema()
        for (version in 1 until QorvelDatabase.Schema.version) {
            val name = copySchema(version)
            SQLiteDatabase.openDatabase(appContext.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE)
                .use { it.version = version.toInt() }

            openThroughProductionDriver(name)

            assertEquals("user_version after migrating from $version", QorvelDatabase.Schema.version, userVersion(name))
            assertEquals("schema after migrating from $version", expected, readSchema(name))
        }
    }

    /** What a version published before the summaries of the series leaves on a device: these and the vault come at once, empty. */
    @Test
    fun aFilledDatabaseOfVersion33KeepsEveryRow() = assertKeepsEveryRow(33, KeptRows.OF_VERSION_33, VAULT_TABLES + "movie_seen" + "series_summary" + "episode_summary")

    /** What a version published before the titles could be sorted leaves on a device. */
    @Test
    fun aFilledDatabaseOfVersion34KeepsEveryRow() = assertKeepsEveryRow(34, KeptRows.OF_VERSION_34, VAULT_TABLES + "movie_seen")

    /** What the last version published without a vault leaves on a device: every row is still there, and the tables of the vault and of the movies seen are empty. */
    @Test
    fun aFilledDatabaseOfVersion35KeepsEveryRow() = assertKeepsEveryRow(35, KeptRows.OF_VERSION_35, VAULT_TABLES + "movie_seen")

    /** What the last version with a single list for each profile leaves on a device: the lists in place stay as they are, none is to be made again. */
    @Test
    fun aFilledDatabaseOfVersion37KeepsEveryRow() = assertKeepsEveryRow(37, KeptRows.OF_VERSION_37, emptySet())

    private fun assertKeepsEveryRow(version: Int, rows: List<String>, newTables: Set<String>) {
        val name = copySchema(version.toLong())
        SQLiteDatabase.openDatabase(appContext.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.version = version
            (KeptRows.OF_EVERY_VERSION + rows).forEach(db::execSQL)
        }
        val columns = open(name).use(::columnsOf)
        val before = readRows(name, columns)
        assertEquals("tables left empty", emptyList<String>(), before.filterValues { it.isEmpty() }.keys.toList())

        openThroughProductionDriver(name)

        assertEquals(QorvelDatabase.Schema.version, userVersion(name))
        val after = readRows(name, columns)
        assertEquals(before, after.filterKeys { it in before })
        val added = after.filterKeys { it !in before }
        assertEquals(newTables, added.keys)
        assertEquals("rows in the new tables", emptyList<String>(), added.values.flatten())
    }

    private fun SQLiteDatabase.texts(sql: String, column: Int = 0) = rawQuery(sql, null).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(column)) } }

    /** Those of every table but the ones SQLite and Android keep for themselves. */
    private fun columnsOf(db: SQLiteDatabase): Map<String, List<String>> = db.texts("SELECT name FROM sqlite_master WHERE type = 'table'")
        .filterNot { it == "android_metadata" || it.startsWith("sqlite_") || it.startsWith("programme_fts") }
        .associateWith { db.texts("PRAGMA table_info('$it')", column = 1) }

    /** The rows of those tables, as text: what they hold in the columns of [known], and in all those of a table it has not. */
    private fun readRows(name: String, known: Map<String, List<String>>): Map<String, List<String>> = open(name).use { db ->
        columnsOf(db).mapValues { (table, columns) ->
            db.texts("SELECT ${(known[table] ?: columns).joinToString(" || '|' || ") { "quote(\"$it\")" }} FROM $table ORDER BY 1")
        }
    }

    /** Copies the kept schema of [version] into the app's database directory; returns its name. */
    private fun copySchema(version: Long): String {
        val name = "migrations-instrumented-$version.db"
        created += name
        appContext.deleteDatabase(name)
        val target = appContext.getDatabasePath(name)
        target.parentFile?.mkdirs()
        // .db assets are compressed: read them as a stream, never through openFd().
        testContext.assets.open("$version.db").use { input -> target.outputStream().use { input.copyTo(it) } }
        return name
    }

    /** The schema a new database gets from the production driver on this device. */
    private fun freshSchema(): List<SchemaEntry> {
        val name = "migrations-instrumented-fresh.db"
        created += name
        appContext.deleteDatabase(name)
        openThroughProductionDriver(name)
        return readSchema(name)
    }

    /**
     * AndroidSqliteDriver opens the file lazily, on its first statement: without one, neither
     * onCreate nor onUpgrade runs and no file is written.
     */
    private fun openThroughProductionDriver(name: String) {
        DriverFactory(appContext, name).createDriver().use { driver ->
            driver.executeQuery(
                identifier = null,
                sql = "PRAGMA user_version",
                mapper = { cursor -> QueryResult.Value(cursor.next().value) },
                parameters = 0,
            ).value
        }
    }

    private fun userVersion(name: String): Long = open(name).use { it.version.toLong() }

    /** sqlite_master without rootpage (the Android driver shifts it) nor the driver's own table. */
    private fun readSchema(name: String): List<SchemaEntry> = open(name).use { db ->
        db.rawQuery(
            "SELECT type, name, tbl_name, sql FROM sqlite_master WHERE name <> 'android_metadata' ORDER BY type, name",
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(SchemaEntry(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3)))
                }
            }
        }
    }

    private fun open(name: String): SQLiteDatabase =
        SQLiteDatabase.openDatabase(appContext.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READONLY)

    private data class SchemaEntry(val type: String, val name: String, val tableName: String, val sql: String?)

    private companion object {
        val VAULT_TABLES = setOf("vault", "keyring", "outbox", "sync_cursor", "entry_seen", "counters_covered", "snapshot_read")
        val SCHEMA_FILE = Regex("""^(\d+)\.db$""")
    }
}
