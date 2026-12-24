package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.core.refresh.refreshPlan
import java.io.File
import java.io.RandomAccessFile
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.createTempDirectory
import kotlin.io.path.readSymbolicLink
import org.junit.Assume
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DriverFactoryTest {

    private val folder: File = createTempDirectory("driver-factory").toFile()
    private val file = File(folder, "qorvel-test.db")
    private val aside = File("${file.path}.aside")
    private val unfinished = File("${file.path}.aside.part")

    @AfterTest
    fun deleteFiles() {
        folder.deleteRecursively()
    }

    @Test
    fun newFileGetsTheCurrentSchemaVersion() {
        DriverFactory(file.path).createDriver().use { driver ->
            val version = driver.executeQuery(
                identifier = null,
                sql = "PRAGMA user_version",
                mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
                parameters = 0,
            ).value
            assertEquals(QorvelDatabase.Schema.version, version)
        }
    }

    @Test
    fun dataSurvivesClosingAndReopeningTheFile() {
        val id = DriverFactory(file.path).createDriver().use { driver ->
            SourceStore(createDatabase(driver), FixedClock(FIXED_INSTANT))
                .add(SourceType.M3U, "Persisted", SourceAddress("example.invalid"))
        }

        DriverFactory(file.path).createDriver().use { driver ->
            val source = SourceStore(createDatabase(driver), FixedClock(FIXED_INSTANT)).get(id)
            assertEquals("Persisted", source?.name)
        }
    }

    @Test
    fun everyOlderKeptSchemaMigratesToTheSchemaOfANewDatabase() {
        val expected = inMemoryDriver().use { schemaOf(it) }
        for (version in 1 until QorvelDatabase.Schema.version) {
            copyKeptSchema(version)

            DriverFactory(file.path).createDriver().use { driver ->
                assertEquals(QorvelDatabase.Schema.version, userVersion(driver), "from version $version")
                assertEquals(expected, schemaOf(driver), "from version $version")
            }
        }
    }

    @Test
    fun aSourceOfVersion2KeepsItsValuesAndItsSecret() {
        copyKeptSchema(
            2,
            "INSERT INTO source (id, type, name, host, max_connections, etag, created_at, updated_at) " +
                "VALUES ('src-1', 'XTREAM', 'Fictive', 'example.invalid:8080', 2, 'e', 3, 4)",
            "INSERT INTO source_secret (source_id, cipher, updated_at) VALUES ('src-1', x'0102', 5)",
        )

        DriverFactory(file.path).createDriver().use { driver ->
            val store = SourceStore(createDatabase(driver), FixedClock(FIXED_INSTANT))
            val source = store.get("src-1")!!
            assertEquals(SourceType.XTREAM, source.type)
            assertEquals("Fictive", source.name)
            assertEquals(2L, source.max_connections)
            assertNull(source.etag, "its logos are to come again")
            assertEquals(3L to 4L, source.created_at to source.updated_at)
            assertEquals(SourceAddress("example.invalid:8080", scheme = "http", basePath = ""), source.address())
            assertNull(source.stream_format)
            assertNull(source.stream_format_override)
            assertContentEquals(byteArrayOf(1, 2), store.secret("src-1"))
        }
    }

    /** Former versions left out of the favourites the channels of a hidden group. */
    @Test
    fun aListOfVersion14IsMadeAgain() = assertMadeAgain(14)

    /** Former versions gave the themes of a country a default place that says the country too. */
    @Test
    fun aListOfVersion20IsMadeAgain() = assertMadeAgain(20)

    private fun assertMadeAgain(version: Long) {
        copyKeptSchema(
            version,
            "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('p', 'Fictive', 1, 1)",
            "INSERT INTO effective_list (profile_id, request, list_id, made_for) VALUES ('p', 'r', 1, 'r')",
        )

        DriverFactory(file.path).createDriver().use { driver ->
            val lists = createDatabase(driver).effectiveListQueries
            assertEquals(listOf("p"), lists.selectOutdated().executeAsList())
            assertEquals(1L, lists.selectByProfile("p").executeAsOne().list_id, "shown until the next one")
        }
    }

    @Test
    fun aDatabaseOfVersion15ForgetsTheLogosInClearAndDownloadsItsListsAgain() {
        copyKeptSchema(
            15,
            "INSERT INTO source (id, type, name, etag, last_modified, last_refreshed_at, last_checked_at, created_at, updated_at) " +
                "VALUES ('s', 'M3U', 'Fictive', 'e', 'm', 5, 6, 3, 4), ('new', 'M3U', 'Fictive', NULL, NULL, NULL, NULL, 3, 4)",
            "INSERT INTO channel (source_id, key, name, logo_url, provider_stream_id, fingerprint, country, country_origin, sort_order, removed_at) VALUES " +
                "('s', 'a', 'One', 'http://logo.invalid/a.png', '1', 'f', 'FR', 'GROUP', 4, NULL), ('s', 'b', 'Two', NULL, '2', 'g', NULL, NULL, 5, 9)",
            "INSERT INTO overlay_field VALUES ('channel_meta/s/a', 'logo', 'http://logo.invalid/mine.png', NULL, 7, 1, 'device')",
        )

        DriverFactory(file.path).createDriver().use { driver ->
            val database = createDatabase(driver)
            assertEquals(
                listOf(listOf("a", "One", null, "1", null, "FR", "4", null), listOf("b", "Two", null, "2", null, null, "5", "9")),
                driver.rows("SELECT key, name, logo_cipher, provider_stream_id, fingerprint, country, sort_order, removed_at FROM channel ORDER BY key"),
            )
            val source = database.sourceQueries.selectById("s").executeAsOne()
            assertEquals(listOf(null, null), listOf(source.etag, source.last_modified), "an unchanged list would leave it without logos")
            assertEquals(5L, source.last_refreshed_at, "its list is still good")
            assertTrue(source.refreshPlan().isDue(FIXED_INSTANT))
            assertNull(database.sourceQueries.selectById("new").executeAsOne().last_checked_at)
            // No key here to encrypt it with: what the user chose is not lost for it.
            assertEquals("http://logo.invalid/mine.png", database.overlayFieldQueries.selectField("channel_meta/s/a", "logo").executeAsOne().value_text)
        }
    }

    /** Its names are read at the next start only. */
    @Test
    fun aChannelTheProviderSaysIsAdultStaysSoUnderTheNextVersion() {
        fun channel(key: String, adult: Int) =
            "INSERT INTO channel (source_id, key, name, provider_stream_id, adult) VALUES ('src-1', '$key', 'Fictive', '$key', $adult)"
        copyKeptSchema(
            16,
            "INSERT INTO source (id, type, name, host, created_at, updated_at) VALUES ('src-1', 'XTREAM', 'Fictive', 'example.invalid', 3, 4)",
            channel("1", adult = 1),
            channel("2", adult = 0),
        )

        DriverFactory(file.path).createDriver().use { driver ->
            assertEquals(listOf(listOf("1", "1"), listOf("2", "0")), driver.rows("SELECT key, adult_found FROM channel ORDER BY key"))
        }
    }

    /** Its titles are in no index yet: the next start is told, unless there is none. */
    @Test
    fun aGuideOfVersion21IsToBeIndexed() {
        val programme = "INSERT INTO programme (id, epg_channel_id, start) VALUES (1, 1, 1), (2, 1, 2)"
        listOf(emptyArray<String>() to null, arrayOf(programme) to "0").forEach { (statements, expected) ->
            copyKeptSchema(21, *statements)
            DriverFactory(file.path).createDriver().use { driver ->
                assertEquals(expected, createDatabase(driver).deviceSettingQueries.selectByKey("titles_indexed_until").executeAsOneOrNull()?.value_)
            }
        }
    }

    /** Its account is to be read again before anything is said of the end of its subscription. */
    @Test
    fun aSourceOfVersion26KeepsItsValuesAndItsSettingsWithoutAnAccountRead() {
        copyKeptSchema(
            26,
            "INSERT INTO source (id, type, name, host, max_connections, stream_format, offset_minutes, created_at, updated_at) " +
                "VALUES ('src-1', 'XTREAM', 'Fictive', 'example.invalid:8080', 3, 'HLS', 30, 3, 4)",
            "INSERT INTO device_setting (key, value, updated_at) VALUES ('fictive_setting', 'kept', 5)",
        )

        DriverFactory(file.path).createDriver().use { driver ->
            val database = createDatabase(driver)
            val source = SourceStore(database, FixedClock(FIXED_INSTANT)).get("src-1")!!
            assertEquals(listOf<Any?>("Fictive", 3L, XtreamStreamFormat.HLS, 30L), listOf(source.name, source.max_connections, source.stream_format, source.offset_minutes))
            assertEquals(SubscriptionEnd.Unread, source.subscriptionEnd(FIXED_INSTANT))
            assertEquals("kept", database.deviceSettingQueries.selectByKey("fictive_setting").executeAsOne().value_)
        }
    }

    @Test
    fun aDamagedDatabaseIsKeptApartWithItsJournalsAndTheNextOneIsNew() {
        val damaged = mapOf("" to "no database at all", "-wal" to "its log", "-shm" to "its index")
        damaged.forEach { (end, content) -> File(file.path + end).writeText(content) }
        val before = folder.list()!!.toSet()
        assertFailsWith<SQLException> { DriverFactory(file.path).createDriver().close() }
        assertEquals("no database at all", file.readText(), "nothing is replaced by itself")
        assertTrue(aside.name !in folder.list()!!, "$before")
        damaged.forEach { (end, content) -> File(file.path + end).writeText(content) }

        DriverFactory(file.path).setAside()

        assertEquals(damaged, damaged.keys.associateWith { File(aside, file.name + it).readText() })
        assertEquals(listOf(aside.name), folder.list()!!.toList())
        DriverFactory(file.path).createDriver().use { assertEquals(QorvelDatabase.Schema.version, userVersion(it)) }
    }

    /** What moves an open file fails on Windows. */
    @Test
    fun aDatabaseThatDidNotOpenIsNotHeldOpen() {
        val open = File("/proc/self/fd")
        Assume.assumeTrue("told by Linux alone", open.isDirectory)
        fun held() = open.listFiles().orEmpty().mapNotNull { runCatching { it.toPath().readSymbolicLink().toString() }.getOrNull() }.filter { it.startsWith(folder.path) }
        file.writeText("no database at all, ".repeat(400))
        assertFailsWith<SQLException> { DriverFactory(file.path).createDriver() }
        assertEquals(emptyList(), held(), "not a database")

        // It opens, and fails as it is migrated.
        copyKeptSchema(1, "DROP TABLE source")
        assertFailsWith<SQLException> { DriverFactory(file.path).createDriver() }
        assertEquals(emptyList(), held(), "half migrated")

        file.delete()
        DriverFactory(file.path).createDriver().use { userVersion(it) }
        assertEquals(emptyList(), held(), "closed")
    }

    /** Opened without its log, the database would lose its last writes. */
    @Test
    fun aMoveCutShortIsUndoneAtTheNextOpeningAndNothingIsLost() {
        DriverFactory(file.path).createDriver().close()
        keepingItsLog("INSERT INTO device_setting (key, value, updated_at) VALUES ('fictive_setting', 'kept', 5)")
        aside.mkdirs()
        File(aside, file.name).writeText("an older copy")
        unfinished.mkdirs()
        assertTrue(File("${file.path}-wal").renameTo(File(unfinished, "${file.name}-wal")))

        DriverFactory(file.path).createDriver().use {
            assertEquals("kept", createDatabase(it).deviceSettingQueries.selectByKey("fictive_setting").executeAsOne().value_)
        }

        assertEquals("an older copy", File(aside, file.name).readText())
        assertFalse(unfinished.exists())
    }

    /** Its journals go first, one after the other: each stop on the way is undone. */
    @Test
    fun aMoveCutShortWhereverItStopsGivesEveryFileBack() {
        val ends = listOf("-wal", "-shm", "-journal")
        for (moved in 1..ends.size) {
            deleteFiles()
            unfinished.mkdirs()
            file.writeText("no database at all")
            ends.forEachIndexed { rank, end -> (if (rank < moved) File(unfinished, file.name + end) else File(file.path + end)).writeText(end) }

            DatabaseFiles(file).recover()

            assertEquals(ends, ends.map { File(file.path + it).readText() }, "$moved moved")
            assertEquals("no database at all", file.readText())
            assertFalse(unfinished.exists() || aside.exists(), "$moved moved")
        }
    }

    @Test
    fun aMoveCutShortOnceTheCopyIsWholeIsEndedAtTheNextOpening() {
        // None before, one before, one half deleted: its database gone, its log left.
        for (former in listOf(emptyList(), listOf("", "-wal"), listOf("-wal"))) {
            deleteFiles()
            if (former.isNotEmpty()) aside.mkdirs()
            former.forEach { File(aside, file.name + it).writeText("an older copy") }
            unfinished.mkdirs()
            File(unfinished, file.name).writeText("damaged")

            DriverFactory(file.path).createDriver().use { assertEquals(QorvelDatabase.Schema.version, userVersion(it)) }

            assertEquals(listOf("damaged"), aside.listFiles()!!.map { it.readText() }, "$former")
            assertFalse(unfinished.exists())
        }
    }

    @Test
    fun aFolderThatTakesNoChangeKeepsTheDatabaseInPlace() {
        file.writeText("damaged")
        assertTrue(folder.setWritable(false))
        try {
            Assume.assumeFalse("root writes everywhere", folder.canWrite())
            assertFailsWith<SetAsideException> { DriverFactory(file.path).setAside() }
            assertEquals("damaged", file.readText())
        } finally {
            folder.setWritable(true)
        }
        DriverFactory(file.path).setAside()
        assertEquals("damaged", File(aside, file.name).readText())
    }

    /** One copy only, the last. */
    @Test
    fun theCopyKeptBeforeGoesOnlyOnceTheNewOneIsWhole() {
        aside.mkdirs()
        File(aside, file.name).writeText("an older copy")
        file.writeText("damaged")
        File("${file.path}-wal").writeText("its log")
        unfinished.mkdirs()
        assertTrue(File("${file.path}-wal").renameTo(File(unfinished, "${file.name}-wal")))

        assertFailsWith<SQLException> { DriverFactory(file.path).createDriver() }
        assertEquals("an older copy", File(aside, file.name).readText(), "the new one lacks the database")
        assertEquals("damaged", file.readText())

        File("${file.path}-wal").delete()
        DriverFactory(file.path).setAside()

        assertEquals(listOf("damaged"), aside.listFiles()!!.map { it.readText() })
        assertFalse(file.exists())
    }

    /** It opens all the same: it would never be told as one to be set aside. An ordinary opening reads nothing through. */
    @Test
    fun aDamageFoundInUseIsLookedForAtTheNextOpeningAlone() {
        damageWithin()
        repeat(2) { DriverFactory(file.path).createDriver().close() }
        assertFalse(note.exists())

        val failure = assertFailsWith<SQLException> { DriverFactory(file.path).createDriver().use { it.rows("SELECT count(value) FROM device_setting WHERE value LIKE 'x%'") } }
        assertTrue("SQLITE_CORRUPT" in failure.message.orEmpty(), failure.message)
        assertTrue(note.exists())

        repeat(2) { assertTrue("SQLITE_CORRUPT" in assertFailsWith<SQLException> { DriverFactory(file.path).createDriver() }.message.orEmpty()) }
        DriverFactory(file.path).setAside()
        assertFalse(note.exists())
        DriverFactory(file.path).createDriver().close()
    }

    @Test
    fun aDatabaseFoundWholeIsReadThroughOnceOnly() {
        DriverFactory(file.path).createDriver().close()
        note.createNewFile()
        DriverFactory(file.path).createDriver().close()
        assertFalse(note.exists())
    }

    /** A transaction cut short: the check rolls its journal back by itself, as it opens the file for writing. */
    @Test
    fun aTransactionCutShortIsNoDamage() {
        copyKeptSchema(1, "INSERT INTO device_setting VALUES ('fictive', 'kept', 5)")
        val kept = File(folder, "kept").apply { mkdirs() }
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { connection ->
            fun run(statement: String) = connection.createStatement().execute(statement)
            // What it writes goes to the file before it ends.
            run("PRAGMA cache_size = 5")
            run("BEGIN")
            run("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 3000) REPLACE INTO device_setting SELECT CASE i WHEN 1 THEN 'fictive' ELSE 'fictive ' || i END, hex(zeroblob(50)), 6 FROM n")
            listOf("", "-journal").forEach { File(file.path + it).copyTo(File(kept, file.name + it)) }
            run("ROLLBACK")
        }
        listOf("", "-journal").forEach { File(kept, file.name + it).copyTo(File(file.path + it), overwrite = true) }
        assertTrue(File("${file.path}-journal").length() > 0, "a journal to roll back")
        note.createNewFile()

        DriverFactory(file.path).createDriver().use {
            assertEquals("kept", createDatabase(it).deviceSettingQueries.selectByKey("fictive").executeAsOne().value_)
            assertEquals(QorvelDatabase.Schema.version, userVersion(it))
        }
        assertFalse(note.exists())
    }

    /** What a migration writes in a damaged file cannot be taken back. */
    @Test
    fun aDatabaseNotedAsDamagedIsReadThroughBeforeItIsMigrated() {
        copyKeptSchema(1, "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 2000) INSERT INTO device_setting SELECT 'fictive ' || i, hex(zeroblob(50)), 5 FROM n")
        damage()
        note.createNewFile()
        val before = file.readBytes()

        assertFailsWith<SQLException> { DriverFactory(file.path).createDriver() }

        assertContentEquals(before, file.readBytes())
        assertTrue(note.exists())
    }

    @Test
    fun aDamageThatCannotBeNotedIsSaid() {
        damageWithin()
        // It leads nowhere: no file is made there.
        note.toPath().createSymbolicLinkPointingTo(File(folder, "nowhere/note").toPath())
        val said = mutableListOf<String>()
        assertFailsWith<SQLException> { DriverFactory(file.path) { said += it }.createDriver().use { it.rows("SELECT count(value) FROM device_setting WHERE value LIKE 'x%'") } }
        assertEquals(listOf("a damage of the database could not be noted"), said.distinct())
    }

    private val note get() = File("${file.path}.damaged")

    /** A database of the current version, whose settings are damaged. */
    private fun damageWithin() {
        DriverFactory(file.path).createDriver().use { driver ->
            createDatabase(driver).transaction { repeat(2_000) { createDatabase(driver).deviceSettingQueries.replace("fictive $it", "x".repeat(100), 5) } }
        }
        damage()
    }

    /** What was written last is spoilt; the first pages, which tell the schema, are not. */
    private fun damage() = RandomAccessFile(file, "rw").use {
        it.seek(it.length() - 20 * 4096L)
        it.write(ByteArray(10 * 4096) { 0x5A })
    }

    /** Runs [statement] and leaves the files as a killed process does: what it wrote is in the log alone. */
    private fun keepingItsLog(statement: String) {
        val kept = File(folder, "kept").apply { mkdirs() }
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { connection ->
            connection.createStatement().execute("PRAGMA wal_autocheckpoint = 0")
            connection.createStatement().execute(statement)
            listOf("", "-wal").forEach { File(file.path + it).copyTo(File(kept, file.name + it)) }
        }
        listOf("", "-wal").forEach { File(kept, file.name + it).copyTo(File(file.path + it), overwrite = true) }
        kept.deleteRecursively()
    }

    /** Puts the kept schema of [version] in [file], as a database created by that version, then runs [statements]. */
    private fun copyKeptSchema(version: Long, vararg statements: String) {
        File(System.getProperty("qorvel.sqldelight.dir"), "databases/$version.db").copyTo(file, overwrite = true)
        // The kept file says version 0: the driver would create the schema over it instead of migrating.
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { connection ->
            (listOf("PRAGMA user_version = $version") + statements).forEach { connection.createStatement().execute(it) }
        }
    }

    private fun userVersion(driver: SqlDriver): Long? = driver.executeQuery(
        identifier = null,
        sql = "PRAGMA user_version",
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
        parameters = 0,
    ).value

    /** sqlite_master as written: type, name, table and the statement text, which a migration must reproduce. */
    private fun schemaOf(driver: SqlDriver): List<List<String?>> = driver.executeQuery(
        identifier = null,
        sql = "SELECT type, name, tbl_name, sql FROM sqlite_master ORDER BY type, name",
        mapper = { cursor ->
            val rows = mutableListOf<List<String?>>()
            while (cursor.next().value) rows += (0..3).map { cursor.getString(it) }
            QueryResult.Value(rows)
        },
        parameters = 0,
    ).value
}
