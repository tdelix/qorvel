package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.refresh.refreshPlan
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import java.io.File
import java.io.RandomAccessFile
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.createTempDirectory
import kotlin.io.path.readSymbolicLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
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
            assertEquals(1L, lists.selectList("p", ALL_SOURCES).executeAsOne().list_id, "shown until the next one")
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
            assertTrue(source.refreshPlan(failed = null).isDue(FIXED_INSTANT))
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

    /** Every row stays as it was, and nothing is written in the tables of the vault. */
    @Test
    fun aDatabaseOfVersion31KeepsEveryRowAndGetsAnEmptyVault() {
        assertKeptWithAnEmptyVault(31, newTables = SERIES_TABLES + SUMMARY_TABLES + "movie_resume")
    }

    @Test
    fun aDatabaseOfVersion32KeepsEveryRowAndGetsAnEmptyVault() {
        assertKeptWithAnEmptyVault(
            32, "INSERT INTO movie_resume (profile_id, source_id, movie_key, position_ms, duration_ms, updated_at) VALUES ('one', 'src-1', 'm', 1000, NULL, 8)",
            newTables = SERIES_TABLES + SUMMARY_TABLES,
        )
    }

    /** As a version published before the summaries leaves it, with something in each of its tables: they and those of the vault come at once. */
    @Test
    fun aDatabaseOfVersion33KeepsAllItHoldsAndGetsAnEmptyVault() {
        val before = assertKeptWithAnEmptyVault(33, *KeptRows.OF_VERSION_33.toTypedArray(), newTables = SUMMARY_TABLES)
        assertEquals(emptySet(), before.filterValues { it.isEmpty() }.keys, "a table this test says nothing of")
    }

    /** As a version published before the titles could be sorted leaves it: what they are sorted by comes with the vault. */
    @Test
    fun aDatabaseOfVersion34KeepsAllItHoldsAndGetsAnEmptyVault() {
        val before = assertKeptWithAnEmptyVault(34, *KeptRows.OF_VERSION_34.toTypedArray())
        assertEquals(emptySet(), before.filterValues { it.isEmpty() }.keys, "a table this test says nothing of")
    }

    /** As the last version published without a vault leaves it, with something in each of its tables. */
    @Test
    fun aDatabaseOfVersion35KeepsAllItHoldsAndGetsAnEmptyVault() {
        val before = assertKeptWithAnEmptyVault(35, *KeptRows.OF_VERSION_35.toTypedArray())
        assertEquals(emptySet(), before.filterValues { it.isEmpty() }.keys, "a table this test says nothing of")
    }

    /** What waits there is still told, and the journal read from where it was. */
    @Test
    fun aDatabaseOfVersion36KeepsItsVault() {
        assertKeptWithAnEmptyVault(
            36, "INSERT INTO vault (id, vault_id, recovery_x25519, recovery_ed25519, last_counter, created_at) VALUES (1, zeroblob(16), zeroblob(32), zeroblob(32), 5, 9)",
            "INSERT INTO outbox (record_id, item, is_element, created_at) VALUES ('layout/one', 'ranking', 0, 1)",
            "INSERT INTO sync_cursor (storage_id, position, updated_at) VALUES ('fictive', '12', 3)",
        )
    }

    /** The list of a profile becomes that of all the sources together: what it shows stays, and none is made again that held. */
    @Test
    fun aDatabaseOfVersion37KeepsTheListsInPlace() {
        copyKeptSchema(37, *(KeptRows.OF_EVERY_VERSION + KeptRows.OF_VERSION_37).toTypedArray())
        val columns = DriverManager.getConnection("jdbc:sqlite:${file.path}").use(::columnsOf)
        val before = DriverManager.getConnection("jdbc:sqlite:${file.path}").use { rowsOf(it, columns) }
        assertEquals(emptySet(), before.filterValues { it.isEmpty() }.keys, "a table this test says nothing of")

        DriverFactory(file.path).createDriver().use { driver ->
            val lists = createDatabase(driver).effectiveListQueries
            assertEquals(listOf(listOf("one", "", "r", "1", "r"), listOf("two", "", "later", "2", "before")), driver.rows("SELECT profile_id, source_id, request, list_id, made_for FROM effective_list ORDER BY profile_id"))
            assertEquals(listOf("two"), lists.selectOutdated().executeAsList(), "that did not hold before")
        }
        assertEquals(before, DriverManager.getConnection("jdbc:sqlite:${file.path}").use { rowsOf(it, columns) })
    }

    /** The third statement of the migration fails, once the table is renamed and the new one made. */
    @Test
    fun aMigrationFromVersion37CutMidwayLeavesTheDatabaseAsItWasAndIsMadeAtTheNextOpening() {
        val others = (KeptRows.OF_EVERY_VERSION + KeptRows.OF_VERSION_37).filterNot { it.startsWith("INSERT INTO effective_list ") }
        copyKeptSchema(
            37, *others.toTypedArray(),
            "DROP TABLE effective_list",
            "CREATE TABLE effective_list (profile_id TEXT NOT NULL PRIMARY KEY, request TEXT, list_id INTEGER, made_for TEXT) WITHOUT ROWID",
            "INSERT INTO effective_list VALUES ('one', 'r', 1, 'r'), ('two', 'later', 2, 'before'), ('unread', NULL, 3, NULL)",
        )
        fun <T> connected(action: (Connection) -> T) = DriverManager.getConnection("jdbc:sqlite:${file.path}").use(action)
        val columns = connected(::columnsOf)
        val before = connected { rowsOf(it, columns) }
        val schema = connected { it.texts("SELECT sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY type, name") }

        assertFailsWith<SQLException> { DriverFactory(file.path).createDriver() }

        assertEquals(listOf("37"), connected { it.texts("PRAGMA user_version") })
        assertEquals(schema, connected { it.texts("SELECT sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY type, name") })
        assertEquals(before, connected { rowsOf(it, columns) })

        connected { it.createStatement().execute("DELETE FROM effective_list WHERE profile_id = 'unread'") }
        val left = connected { rowsOf(it, columns) }
        DriverFactory(file.path).createDriver().use { driver ->
            assertEquals(QorvelDatabase.Schema.version, userVersion(driver))
            assertEquals(listOf(listOf("one", "", "r", "1", "r"), listOf("two", "", "later", "2", "before")), driver.rows("SELECT profile_id, source_id, request, list_id, made_for FROM effective_list ORDER BY profile_id"))
        }
        assertEquals(left, connected { rowsOf(it, columns) })
    }

    /** Returns what each table held. */
    private fun assertKeptWithAnEmptyVault(version: Long, vararg more: String, newTables: List<String> = emptyList()): Map<String, List<String>> {
        val statements = more.toList() + KeptRows.OF_EVERY_VERSION
        copyKeptSchema(version, *statements.toTypedArray())
        val columns = DriverManager.getConnection("jdbc:sqlite:${file.path}").use(::columnsOf)
        val before = DriverManager.getConnection("jdbc:sqlite:${file.path}").use { rowsOf(it, columns) }

        DriverFactory(file.path).createDriver().close()

        val after = DriverManager.getConnection("jdbc:sqlite:${file.path}").use { rowsOf(it, columns) }
        assertEquals(statements.map { it.removePrefix("INSERT INTO ").substringBefore(' ') }.toSet(), before.filterValues { it.isNotEmpty() }.keys)
        assertEquals(before + (newTables + VAULT_TABLES.keys + "movie_seen" - before.keys).associateWith { emptyList() }, after)
        return before
    }

    /** Written out: a column that would hold a key or a secret in clear is not added by a slip. */
    @Test
    fun theTablesOfTheVaultHoldNoKeyInClear() = inMemoryDriver().use { driver ->
        val columns = VAULT_TABLES.keys.associateWith { table ->
            driver.executeQuery(null, "SELECT name FROM pragma_table_info('$table')", { cursor ->
                QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(0)!!) })
            }, 0).value
        }
        assertEquals(VAULT_TABLES, columns)
    }

    @Test
    fun aRowOfTheOutboxIsAChangeOrASealedEntryAndNoIdentifierComesBack() = inMemoryDriver().use { driver ->
        fun sql(statement: String) = driver.execute(null, statement, 0)
        val id = "x'${"0a".repeat(16)}'"
        val change = "INSERT INTO outbox (record_id, item, is_element, created_at) VALUES ('layout/one', 'ranking', 0, 1)"
        sql(change)
        assertFails { sql(change) }
        sql("DELETE FROM outbox")
        sql(change)
        assertEquals(2, driver.executeQuery(null, "SELECT id FROM outbox", { cursor -> cursor.next(); QueryResult.Value(cursor.getLong(0)) }, 0).value)

        sql("INSERT INTO outbox (counter, entry_id, sealed, created_at) VALUES (1, $id, x'01', 1)")
        // The same number twice, an identifier of another size, none, both states at once, neither.
        listOf(
            "(counter, entry_id, sealed, created_at) VALUES (1, x'${"0b".repeat(16)}', x'01', 1)",
            "(counter, entry_id, sealed, created_at) VALUES (2, x'0b', x'01', 1)",
            "(counter, sealed, created_at) VALUES (2, x'01', 1)",
            "(record_id, item, is_element, counter, created_at) VALUES ('layout/one', 'other', 0, 3, 1)",
            "(created_at) VALUES (1)",
        ).forEach { row -> assertFails(row) { sql("INSERT INTO outbox $row") } }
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

    /** SQLite opens it without a word: the app would write there what the newer one cannot read, or fail on a table it does not know. */
    @Test
    fun aDatabaseOfANewerVersionIsNeitherOpenedNorTakenForADamagedOne() {
        val newer = QorvelDatabase.Schema.version + 1
        DriverFactory(file.path).createDriver().use { driver -> driver.execute(null, "PRAGMA user_version = $newer", 0) }
        val warned = mutableListOf<String>()

        val failure = assertFailsWith<NewerDatabaseException> { DriverFactory(file.path, warned::add).createDriver() }

        assertFalse(desktopStorageMayPass(failure), "it is not to be tried again by itself")
        assertFalse(File("${file.path}.damaged").exists())
        assertEquals(emptyList(), warned)
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { connection ->
            connection.createStatement().executeQuery("PRAGMA user_version").use { assertEquals(newer, it.getLong(1)) }
        }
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

    /** What is kept of its series stays, without a summary; it is not read again for that. */
    @Test
    fun theEpisodesOfVersion33StayAndHaveNoSummaryYet() {
        copyKeptSchema(
            33,
            "INSERT INTO source (id, type, name, host, created_at, updated_at) VALUES ('s', 'XTREAM', 'Fictive', 'example.invalid', 3, 4)",
            "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('p', 'Fictive', 1, 1)",
            "INSERT INTO series (source_id, key, name) VALUES ('s', '1', 'Fictive')",
            "INSERT INTO episode (source_id, series_key, key, season, number, title, duration_ms, extension, image_cipher, sort_order) VALUES " +
                "('s', '1', 'b', 1, 2, 'Second', NULL, 'mp4', NULL, 1), ('s', '1', 'a', 1, 1, 'First', 60000, 'mkv', x'0102', 0)",
            "INSERT INTO episode_list (source_id, series_key, read_at) VALUES ('s', '1', 7)",
            "INSERT INTO episode_resume (profile_id, source_id, series_key, episode_key, position_ms, updated_at) VALUES ('p', 's', '1', 'b', 5, 8)",
            "INSERT INTO episode_seen (profile_id, source_id, series_key, episode_key, seen_at) VALUES ('p', 's', '1', 'a', 9)",
        )

        DriverFactory(file.path).createDriver().use { driver ->
            assertEquals(
                listOf(listOf("a", "1", "1", "First", "60000", "mkv", "0102", "0"), listOf("b", "1", "2", "Second", null, "mp4", "", "1")),
                driver.rows("SELECT key, season, number, title, duration_ms, extension, hex(image_cipher), sort_order FROM episode ORDER BY sort_order"),
            )
            assertEquals(listOf(listOf("7")), driver.rows("SELECT read_at FROM episode_list"))
            assertEquals(listOf(listOf("0", "0")), driver.rows("SELECT (SELECT count(*) FROM series_summary), (SELECT count(*) FROM episode_summary)"))
            assertEquals(listOf(listOf("b", "5")), driver.rows("SELECT episode_key, position_ms FROM episode_resume"))
            assertEquals(listOf(listOf("a")), driver.rows("SELECT episode_key FROM episode_seen"))
        }
    }

    /** What each title can be sorted by is not known yet: its catalogue is shown as it was, and is to be read once more. */
    @Test
    fun theCataloguesOfVersion34StayAndAreEachToBeReadOnceMore() {
        copyKeptSchema(
            34,
            *listOf("a", "b", "c").map { "INSERT INTO source (id, type, name, host, created_at, updated_at) VALUES ('$it', 'XTREAM', 'Fictive', 'example.invalid', 3, 4)" }.toTypedArray(),
            "INSERT INTO movie_category (source_id, key, name, sort_order) VALUES ('a', '7', 'Action', 0)",
            "INSERT INTO movie (source_id, key, name, category_key, poster_cipher, extension) VALUES ('a', '2', 'Two', '7', x'05', 'mkv'), ('a', '1', 'One', '7', NULL, 'mp4'), ('a', '4', '|FR| Alpha', '7', NULL, 'mp4')",
            "INSERT INTO series (source_id, key, name, category_key, poster_cipher) VALUES ('a', '3', 'Three', '7', x'06')",
            "INSERT INTO device_setting (key, value, updated_at) VALUES ('movies_read:a', '1700000000000', 5), ('movies_read:b', 'part', 5), ('movies_read:c', 'expired', 5), " +
                "('series_read:a', '1700000000000', 5), ('shrunk:movies_read:b', '3', 5), ('fictive', '1700000000000', 5)",
        )

        DriverFactory(file.path).createDriver().use { driver ->
            val database = createDatabase(driver)
            val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), Dispatchers.IO)
            val movies = MovieStore(database, vault, FixedClock(FIXED_INSTANT), Dispatchers.IO)
            val series = SeriesStore(database, vault, FixedClock(FIXED_INSTANT), Dispatchers.IO)
            runBlocking {
                for (sort in listOf(TitleSort.BY_NAME, TitleSort(TitleOrder.ADDED), TitleSort(TitleOrder.YEAR), TitleSort(TitleOrder.RATING), TitleSort(TitleOrder.PROVIDER))) {
                    assertEquals(listOf("One", "Two", "|FR| Alpha"), movies.movies("a", "7", sort = sort).movies.map { it.name }, "$sort")
                }
                assertEquals(listOf("Three"), series.inCategory("a", "7").series.map { it.name })
                assertEquals(listOf(MoviesHeld.Whole(null), MoviesHeld.Part, MoviesHeld.Whole(null)), listOf("a", "b", "c").map { movies.held(it) })
                assertEquals(listOf(MoviesHeld.Whole(null), MoviesHeld.Nothing), listOf("a", "b").map { series.held(it) })
                assertEquals(emptySet(), movies.sortable("a").first())

                movies.write("a", emptyList(), flowOf(ReadMovie("1", "One", "7", null, "mkv"), ReadMovie("4", "|FR| Alpha", "7", null, "mp4")))
                assertEquals(listOf("|FR| Alpha", "One"), movies.movies("a", "7").movies.map { it.name }, "by what is shown, once read")
                assertEquals(MoviesHeld.Whole(FIXED_INSTANT), movies.held("a"), "read once, then as before")
            }
            assertEquals(listOf(listOf("3"), listOf("1700000000000")), driver.rows("SELECT value FROM device_setting WHERE key IN ('shrunk:movies_read:b', 'fictive') ORDER BY key DESC"))
        }
    }

    private fun Connection.texts(sql: String) = createStatement().executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }

    private fun columnsOf(connection: Connection): Map<String, List<String>> =
        connection.texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'programme_fts%'")
            .associateWith { connection.texts("SELECT name FROM pragma_table_info('$it')") }

    /** The rows of every table but the one SQLite counts in, as text: what they hold in the columns of [known], and in all those of a table it has not. */
    private fun rowsOf(connection: Connection, known: Map<String, List<String>>): Map<String, List<String>> = columnsOf(connection).mapValues { (table, columns) ->
        connection.texts("SELECT ${(known[table] ?: columns).joinToString(" || '|' || ") { "quote(\"$it\")" }} FROM $table ORDER BY 1")
    }

    /** Puts the kept schema of [version] in [file], as a database created by that version, then runs [statements]. */
    private fun copyKeptSchema(version: Long, vararg statements: String) {
        File(System.getProperty("qorvel.sqldelight.dir"), "databases/$version.db").copyTo(file, overwrite = true)
        // The kept file says version 0: the driver would create the schema over it instead of migrating.
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { connection ->
            (listOf("PRAGMA user_version = $version") + statements).forEach { connection.createStatement().execute(it) }
        }
    }

    private companion object {
        val SERIES_TABLES = listOf("series_category", "series", "series_import", "episode", "episode_list", "episode_resume", "series_watched", "episode_seen")
        val SUMMARY_TABLES = listOf("series_summary", "episode_summary")
        val VAULT_TABLES = mapOf(
            "vault" to listOf("id", "vault_id", "recovery_x25519", "recovery_ed25519", "last_counter", "created_at"),
            "keyring" to listOf("version", "epoch", "sha256", "sealed", "accepted_at"),
            "outbox" to listOf("id", "record_id", "item", "is_element", "counter", "entry_id", "sealed", "created_at"),
            "sync_cursor" to listOf("storage_id", "position", "updated_at"),
            "entry_seen" to listOf("author", "counter", "body_sha256"),
            "counters_covered" to listOf("author", "seen"),
            "snapshot_read" to listOf("storage_id", "header_sha256", "epoch", "entry_count", "byte_count", "is_whole"),
        )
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
