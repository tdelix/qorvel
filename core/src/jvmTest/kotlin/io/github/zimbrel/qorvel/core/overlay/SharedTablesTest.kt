package io.github.zimbrel.qorvel.core.overlay

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The rows of a device that shared nothing yet, read as records. Fictive values only. */
class SharedTablesTest {
    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = FixedClock(FIXED_INSTANT)
    private val store = SourceStore(database, clock)
    private lateinit var vault: SecretVault
    private lateinit var registry: SourceRegistry
    private lateinit var guides: GuideStore
    private lateinit var tables: SharedTables

    @AfterTest
    fun closeDriver() = driver.close()

    /** Runs [body] with a vault over the rows of the database, as on a device. */
    private fun test(body: suspend () -> Unit) = testScope.runTest {
        vault = CipherSecretVault.open(AesGcmCipher.sessionKey(), store, io)
        registry = SourceRegistry(store, vault, io)
        guides = GuideStore(database, vault, EpgMatchStore(database, io), clock, io)
        tables = SharedTables(database, registry, guides, io)
        body()
    }

    @Test
    fun theSourcesAreReadWithTheirSecretsEachAtTheDateOfItsChange() = test {
        val panel = registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        val list = registry.add("List", null, SourceSecrets.M3u("https://example.invalid/fictive-list.m3u"))
        sql("UPDATE source SET last_refreshed_at = 1, updated_at = ${NOW - 50}, max_connections = 3")
        sql("UPDATE source_secret SET updated_at = ${NOW - 90}")

        val fields = kept { tables.sources(TOLD) }

        val contents = fields.byRecord { SourceContent.of(it) }
        assertEquals(
            mapOf<String, SourceContent?>(
                "source/$panel" to SourceContent(
                    SourceType.XTREAM, "Panel", "example.invalid", "http", "", null, 0, DAY_MS, null, NOW,
                    mapOf(USERNAME to "fictive-user", PASSWORD to "fictive-pass"),
                ),
                "source/$list" to SourceContent(
                    SourceType.M3U, "List", null, "http", "", null, 0, DAY_MS, 3, NOW + 1, mapOf(LIST_URL to "https://example.invalid/fictive-list.m3u"),
                ),
            ),
            contents,
        )
        val (secrets, others) = fields.partition { it.field in SECRET_FIELDS }
        assertEquals(setOf(Hlc(NOW - 90, 0, "device-a")), secrets.map { it.hlc }.toSet())
        assertEquals(setOf(Hlc(NOW - 50, 0, "device-a")), others.map { it.hlc }.toSet())
        assertFalse("fictive" in "$fields $contents")
    }

    @Test
    fun aSourceGivenAnotherAddressIsToldBeforeItsNextImport() = test {
        val moved = registry.add("Moved", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        sql("UPDATE source SET created_at = 5, updated_at = 5, last_refreshed_at = 6")
        registry.update(moved, "Moved", SourceAddress("other.invalid"), null)
        assertEquals(null, store.get(moved)?.last_refreshed_at)

        assertEquals("other.invalid", tables.sources(TOLD).byRecord { SourceContent.of(it) }.values.single()?.host)
    }

    @Test
    fun aSourceNeverImportedIsNotToldAndASecretThatNoLongerDecryptsIsLeftOut() = test {
        val lost = registry.add("Lost", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        sql("UPDATE source SET last_refreshed_at = 1")
        registry.add("New", null, SourceSecrets.M3u("https://example.invalid/list.m3u"))
        vault.remove(SecretField.USERNAME.keyOf(lost))

        val fields = tables.sources(TOLD)

        assertEquals(setOf("source/$lost"), fields.map { it.recordId }.toSet())
        // Not cleared either: the other devices would lose them.
        assertTrue(fields.none { it.field in SECRET_FIELDS })
        assertEquals("Lost", assertNotNull(fields.byRecord { SourceContent.of(it) }.values.single()).name)
    }

    @Test
    fun theGuidesAreReadWithTheirAddress() = test {
        val guide = guides.add("https://example.invalid/fictive-guide.xml", offsetMinutes = -60, refreshIntervalMs = 5)
        sql("INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at, announced_by) VALUES ('lost', x'00', 7, 1, 2, 'S')")

        val fields = kept { tables.guides(TOLD) }

        assertEquals(
            mapOf<String, GuideContent?>("epg_source/lost" to GuideContent(null, 0, 7, 1, "S"), "epg_source/$guide" to GuideContent("https://example.invalid/fictive-guide.xml", -60, 5, NOW)),
            fields.byRecord { GuideContent.of(it) },
        )
        assertEquals(setOf(Hlc(2, 0, "device-a")), fields.filter { it.recordId == "epg_source/lost" }.map { it.hlc }.toSet())
        assertFalse("fictive" in "$fields")
    }

    @Test
    fun theLinksOfTheGuidesAreReadForTheSourcesThatAreTold() = test {
        val told = registry.add("Told", null, SourceSecrets.M3u("https://example.invalid/list.m3u"))
        sql("UPDATE source SET last_refreshed_at = 1")
        val new = registry.add("New", null, SourceSecrets.M3u("https://example.invalid/other.m3u"))
        val guide = guides.add("https://example.invalid/guide.xml")
        listOf(told, new).forEach { guides.link(it, guide, GuideOrigin.MANUAL) }

        val links = tables.links(TOLD)

        assertEquals(listOf(OverlaySetEntry("source/$told", "epg_source/$guide", TOLD, removedAtMillis = null)), links)
        assertEquals(setOf(guide), OverlayState().mergedWith(tables.guides(TOLD), links).guidesOf(told))
    }

    /** Written as SQL, as the devices of the users hold them. */
    @Test
    fun theProfilesAndWhatTheyWatchedAreReadAsTheyAreStored() = test {
        sql("INSERT INTO profile (id, name, created_at, updated_at) VALUES ('one', '@default', 10, 20)")
        sql(
            "INSERT INTO profile (id, name, is_child, pin_hash, pin_salt, rating_cap, ui_language, audio_languages, subtitle_languages, created_at, updated_at, " +
                "pin_failures, accent, background) VALUES ('two', 'Zoé', 1, x'0AFF', x'01', 12, 'fr', 'fr,nl', '', 11, ${NOW + 1}, 3, '#102030', 'night')",
        )
        sql("INSERT INTO history VALUES ('one', 'S', 't:a/b', 30, 60000), ('two', 'S', 'x', ${NOW + 5}, 1)")

        val profiles = kept { tables.profiles(TOLD) }
        assertEquals(
            mapOf<String, ProfileContent?>(
                "profile/one" to ProfileContent("@default", false, null, null, null, null, null, null, null, 10),
                "profile/two" to ProfileContent("Zoé", true, PinDigest("0aff", "01"), 12, "fr", "fr,nl", "", "#102030", "night", 11),
            ),
            profiles.byRecord { ProfileContent.of(it) },
        )
        // The second was changed under a clock ahead of the present one.
        assertEquals(mapOf("profile/one" to setOf(Hlc(20, 0, "device-a")), "profile/two" to setOf(TOLD)), profiles.clocks())
        assertFalse("0aff" in "$profiles")

        val history = kept { tables.history(TOLD) }
        assertEquals(
            mapOf<String, WatchedChannel?>("history/one/S/t:a%2Fb" to WatchedChannel(30, 60_000), "history/two/S/x" to WatchedChannel(NOW + 5, 1)),
            history.byRecord { WatchedChannel.of(it) },
        )
        assertEquals(mapOf("history/one/S/t:a%2Fb" to setOf(Hlc(30, 0, "device-a")), "history/two/S/x" to setOf(TOLD)), history.clocks())
    }

    @Test
    fun whereAMovieStoppedIsReadWithTheNameOfTheDevice() = test {
        sql("INSERT INTO profile (id, name, created_at, updated_at) VALUES ('one', 'One', 1, 1), ('two', 'Two', 2, 2)")
        sql("INSERT INTO movie_resume VALUES ('one', 'S', 'm/1', 60000, 600000, 30), ('two', 'S', 'm/1', 5000, NULL, ${NOW + 5})")

        val movies = kept { tables.movies(TOLD, "Living room") }

        assertEquals(
            mapOf<String, ResumePoint?>(
                "resume/one/movie/S/m%2F1" to ResumePoint(60_000, 600_000, "Living room", 30),
                "resume/two/movie/S/m%2F1" to ResumePoint(5_000, null, "Living room", NOW + 5),
            ),
            movies.byRecord { ResumePoint.of(it) },
        )
        assertEquals(mapOf("resume/one/movie/S/m%2F1" to setOf(Hlc(30, 0, "device-a")), "resume/two/movie/S/m%2F1" to setOf(TOLD)), movies.clocks())
    }

    @Test
    fun theVaultAndTheRecordsCallTheSecretsAlike() = assertEquals(SOURCE_SECRETS, SecretField.entries.map { it.fieldName }.toSet())

    /** What [read] gives, no row of any table having changed. */
    private suspend fun kept(read: suspend () -> List<OverlayField>): List<OverlayField> {
        val before = rows()
        return read().also { assertEquals(before, rows()) }
    }

    private fun rows(): Map<String, List<String>> = listOf("source", "source_secret", "epg_source", "profile", "history", "movie_resume", "overlay_field", "device_setting").associateWith { table ->
        val columns = texts("SELECT name FROM pragma_table_info('$table')")
        texts("SELECT ${columns.joinToString(" || '|' || ") { "quote(\"$it\")" }} FROM $table ORDER BY 1")
    }

    private fun texts(query: String): List<String> =
        driver.executeQuery(null, query, { cursor -> QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(0)!!) }) }, 0).value

    private fun sql(statement: String) {
        driver.execute(null, statement, 0)
    }

    private fun <T> List<OverlayField>.byRecord(read: (Map<String, OverlayField>) -> T): Map<String, T> =
        groupBy { it.recordId }.mapValues { (_, fields) -> read(fields.associateBy { it.field }) }

    private fun List<OverlayField>.clocks() = groupBy({ it.recordId }, { it.hlc }).mapValues { it.value.toSet() }

    private companion object {
        val NOW = FIXED_INSTANT.toEpochMilliseconds()
        const val DAY_MS = 86_400_000L
        val TOLD = Hlc(NOW, 4, "device-a")
    }
}
