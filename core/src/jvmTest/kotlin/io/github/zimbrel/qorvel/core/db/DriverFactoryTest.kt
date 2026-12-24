package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.core.refresh.refreshPlan
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DriverFactoryTest {

    private val file: File = File.createTempFile("qorvel-test", ".db").also { it.delete() }

    @AfterTest
    fun deleteFile() {
        file.delete()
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

    /** As the last version published without a vault leaves it, with something in each of its tables. */
    @Test
    fun aDatabaseOfVersion34KeepsAllItHoldsAndGetsAnEmptyVault() {
        val before = assertKeptWithAnEmptyVault(34, *KeptRows.OF_VERSION_34.toTypedArray())
        assertEquals(emptySet(), before.filterValues { it.isEmpty() }.keys, "a table this test says nothing of")
    }

    /** What waits there is still told, and the journal read from where it was. */
    @Test
    fun aDatabaseOfVersion35KeepsItsVault() {
        assertKeptWithAnEmptyVault(
            35, "INSERT INTO vault (id, vault_id, recovery_x25519, recovery_ed25519, last_counter, created_at) VALUES (1, zeroblob(16), zeroblob(32), zeroblob(32), 5, 9)",
            "INSERT INTO outbox (record_id, item, is_element, created_at) VALUES ('layout/one', 'ranking', 0, 1)",
            "INSERT INTO sync_cursor (storage_id, position, updated_at) VALUES ('fictive', '12', 3)",
        )
    }

    /** Returns what each table held. */
    private fun assertKeptWithAnEmptyVault(version: Long, vararg more: String, newTables: List<String> = emptyList()): Map<String, List<String>> {
        val statements = more.toList() + KeptRows.OF_EVERY_VERSION
        copyKeptSchema(version, *statements.toTypedArray())
        val before = DriverManager.getConnection("jdbc:sqlite:${file.path}").use(::rowsOf)

        DriverFactory(file.path).createDriver().close()

        val after = DriverManager.getConnection("jdbc:sqlite:${file.path}").use(::rowsOf)
        assertEquals(statements.map { it.removePrefix("INSERT INTO ").substringBefore(' ') }.toSet(), before.filterValues { it.isNotEmpty() }.keys)
        assertEquals(before + (newTables + VAULT_TABLES.keys - before.keys).associateWith { emptyList() }, after)
        return before
    }

    /** The rows of every table but the one SQLite counts in, as text. */
    private fun rowsOf(connection: Connection): Map<String, List<String>> {
        fun texts(sql: String) = connection.createStatement().executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        val tables = texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'programme_fts%'")
        return tables.associateWith { table ->
            texts("SELECT ${texts("SELECT name FROM pragma_table_info('$table')").joinToString(" || '|' || ") { "quote(\"$it\")" }} FROM $table ORDER BY 1")
        }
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
