package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.uuid.Uuid

class SourceStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val store = SourceStore(database, FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    @Test
    fun addedSourceReadsBackWithItsFieldsAndUtcMillis() {
        val id = store.add(SourceType.XTREAM, "Fictional provider", SourceAddress("example.invalid"))

        val source = store.get(id)!!
        assertEquals(id, source.id)
        assertEquals(SourceType.XTREAM, source.type)
        assertEquals("Fictional provider", source.name)
        assertEquals("example.invalid", source.host)
        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), source.created_at)
        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), source.updated_at)
    }

    @Test
    fun sourcesOfOneMillisecondKeepTheOrderTheyWereAddedInWhichTheirDatesTell() {
        val ids = List(4) { store.add(SourceType.M3U, "$it", SourceAddress("example.invalid")) }

        assertEquals(ids, store.all().map { it.id })
        assertEquals(List(4) { FIXED_INSTANT.toEpochMilliseconds() + it }, store.all().map { it.created_at })
    }

    @Test
    fun sourcesAlreadyOfOneMillisecondAreInOneOrderWhateverTheirRows() {
        listOf("b", "c", "a").forEach { driver.execute(null, "INSERT INTO source (id, type, name, created_at, updated_at) VALUES ('$it', 'M3U', '$it', 5, 5)", 0) }

        assertEquals(listOf("a", "b", "c"), store.all().map { it.id })
        driver.execute(null, "UPDATE source SET created_at = CASE id WHEN 'a' THEN 9 WHEN 'b' THEN 6 ELSE 5 END", 0)
        assertEquals(listOf("c", "b", "a"), store.all().map { it.id }, "the dates first")
    }

    @Test
    fun newSourceGetsOneConnectionAndADailyRefreshByDefault() {
        val source = store.get(store.add(SourceType.M3U, "Defaults", SourceAddress("example.invalid")))!!

        assertEquals(1L, source.max_connections)
        assertEquals(24 * 60 * 60 * 1000L, source.refresh_interval_ms)
        assertNull(source.etag)
        assertNull(source.last_refreshed_at)
    }

    @Test
    fun sourcesGetDistinctRandomVersion4Uuids() {
        val first = store.add(SourceType.M3U, "First", SourceAddress("example.invalid"))
        val second = store.add(SourceType.M3U, "Second", SourceAddress("example.invalid"))

        assertNotEquals(first, second)
        listOf(first, second).forEach { id ->
            assertEquals(id, Uuid.parse(id).toString())
            assertEquals('4', id[14], "UUID version of $id")
        }
    }

    @Test
    fun sourceWithoutHostReadsBackWithNullHost() {
        val id = store.add(SourceType.M3U, "Local file", address = null)

        val source = store.get(id)!!
        assertNull(source.host)
        assertEquals("http", source.scheme)
        assertEquals("", source.base_path)
        assertNull(source.address())
    }

    @Test
    fun anAddressUnderAPathReadsBackTheSame() {
        val address = SourceAddress("[2001:db8::1]:8443", "https", "/panel")

        val source = store.get(store.add(SourceType.XTREAM, "Under a path", address, XtreamStreamFormat.HLS))!!

        assertEquals("https", source.scheme)
        assertEquals("[2001:db8::1]:8443", source.host)
        assertEquals("/panel", source.base_path)
        assertEquals(address, source.address())
        assertEquals(XtreamStreamFormat.HLS, source.stream_format_override)
        assertNull(source.stream_format)
    }

    @Test
    fun sourcesAreListedInTheOrderTheyWereAddedTwoAlikeIncluded() {
        // The fixed clock gives them all the same creation time.
        val ids = (1..5).map { store.add(SourceType.XTREAM, "Twin", SourceAddress("example.invalid")) }

        assertEquals(ids, store.all().map { it.id })
    }

    @Test
    fun anUpdateChangesWhatTheUserSetsAndNothingElse() {
        val id = store.add(SourceType.XTREAM, "Before", SourceAddress("example.invalid"))
        val other = store.add(SourceType.XTREAM, "Other", SourceAddress("example.invalid"))
        val before = fetched(id)
        val untouched = store.get(other)
        val later = FIXED_INSTANT + 1.hours

        val address = SourceAddress("moved.invalid:8443", "https", "/panel")
        SourceStore(database, FixedClock(later)).update(id, "After", address, XtreamStreamFormat.HLS)

        assertEquals(
            before.copy(
                name = "After", host = "moved.invalid:8443", scheme = "https", base_path = "/panel",
                stream_format_override = XtreamStreamFormat.HLS, updated_at = later.toEpochMilliseconds(),
                etag = null, last_modified = null, last_checked_at = null, last_refreshed_at = null, stream_format = null,
                max_connections = 1, subscription = null, subscription_end = null,
            ),
            store.get(id),
        )
        assertEquals(untouched, store.get(other))
    }

    @Test
    fun aRenameKeepsWhatTheLastFetchGaveAndNewSecretsForgetIt() {
        val address = SourceAddress("example.invalid")
        val id = store.add(SourceType.XTREAM, "Before", address)
        val before = fetched(id)

        store.update(id, "Renamed", address, streamFormatOverride = null)
        assertEquals(before.copy(name = "Renamed"), store.get(id))

        store.update(id, "Renamed", address, streamFormatOverride = null, newSecrets = true)
        assertEquals(
            before.copy(
                name = "Renamed", etag = null, last_modified = null, last_checked_at = null, last_refreshed_at = null,
                stream_format = null, max_connections = 1, subscription = null, subscription_end = null,
            ),
            store.get(id),
        )
    }

    /** Only an Xtream account tells its limit; the others have the one the user set, kept as his other settings are. */
    @Test
    fun aLimitTheUserSetOutlivesAMove() {
        listOf(SourceType.M3U, SourceType.STALKER).forEach { type ->
            val id = store.add(type, "Before", SourceAddress("example.invalid"))
            fetched(id)

            store.update(id, "Moved", SourceAddress("moved.invalid"), streamFormatOverride = null, newSecrets = true)

            assertEquals(3L, store.get(id)!!.max_connections)
        }
    }

    @Test
    fun theOffsetChangesAloneAndSurvivesTheOtherSettings() {
        val address = SourceAddress("example.invalid")
        val id = store.add(SourceType.XTREAM, "Shifted", address)
        val other = store.add(SourceType.XTREAM, "Other", address)
        val before = fetched(id)
        assertEquals(0L, before.offset_minutes)

        val later = FIXED_INSTANT + 1.hours
        SourceStore(database, FixedClock(later)).setOffset(id, -90)
        val shifted = before.copy(offset_minutes = -90L, updated_at = later.toEpochMilliseconds())
        assertEquals(shifted, store.get(id), "the last fetch stays: it spoke of the same list")
        assertEquals(0L, store.get(other)!!.offset_minutes)

        store.update(id, "Moved", SourceAddress("moved.invalid"), streamFormatOverride = null, newSecrets = true)
        assertEquals(-90L, store.get(id)!!.offset_minutes)
    }

    @Test
    fun deletingASourceRemovesItsSecretChannelsAndGroupsOnly() {
        val ids = listOf("To delete", "To keep").map { store.add(SourceType.STALKER, it, SourceAddress("example.invalid")) }
        ids.forEach { id ->
            store.putSecret(id, byteArrayOf(1, 2, 3))
            putCache(id)
        }

        store.delete(ids[0])

        assertNull(store.get(ids[0]))
        assertNull(store.secret(ids[0]))
        assertEquals(0 to 0, cached(ids[0]))
        assertEquals(ids[1], store.all().single().id)
        assertContentEquals(byteArrayOf(1, 2, 3), store.secret(ids[1]))
        assertEquals(1 to 1, cached(ids[1]))
    }

    @Test
    fun theSourceTableHoldsOnlyTheColumnsReviewedHere() {
        // A column added here holds nothing secret: credentials, MAC and full addresses go to the vault.
        val columns = driver.executeQuery(
            identifier = null,
            sql = "PRAGMA table_info(source)",
            mapper = { cursor ->
                val names = mutableListOf<String>()
                while (cursor.next().value) names += cursor.getString(1)!!
                QueryResult.Value(names)
            },
            parameters = 0,
        ).value
        assertEquals(
            listOf(
                "id", "type", "name", "host", "max_connections", "refresh_interval_ms", "etag", "last_modified",
                "last_checked_at", "last_refreshed_at", "created_at", "updated_at", "scheme", "base_path",
                "stream_format", "stream_format_override", "offset_minutes", "failure", "shrunk_to", "subscription", "subscription_end",
            ),
            columns,
        )
    }

    @Test
    fun secretReadsBackByteForByteAndIsReplacedByASecondPut() {
        val id = store.add(SourceType.XTREAM, "With secret", SourceAddress("example.invalid"))

        store.putSecret(id, byteArrayOf(9, 8, 7))
        assertContentEquals(byteArrayOf(9, 8, 7), store.secret(id))

        store.putSecret(id, byteArrayOf(4, 5))
        assertContentEquals(byteArrayOf(4, 5), store.secret(id))
    }

    @Test
    fun secretWriteStampsUpdatedAtInUtcMillis() {
        val id = store.add(SourceType.XTREAM, "Stamped", SourceAddress("example.invalid"))

        store.putSecret(id, byteArrayOf(1))

        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), database.sourceQueries.selectSecretUpdatedAt(id).executeAsOne())
    }

    /** The source [id] as a fetch leaves it, with settings of its own. */
    private fun fetched(id: String): Source {
        driver.execute(
            identifier = null,
            sql = "UPDATE source SET etag = 'e', last_modified = 'm', last_checked_at = 5, last_refreshed_at = 6, " +
                "stream_format = 'HLS', max_connections = 3, refresh_interval_ms = 7, subscription = 'ENDS', subscription_end = 8 WHERE id = '$id'",
            parameters = 0,
        )
        return store.get(id)!!
    }

    private fun putCache(sourceId: String) {
        database.providerGroupQueries.replace(sourceId, "g", "Group", 0L, 0L, 0L)
        database.channelImportQueries.replace(
            source_id = sourceId, key = "c", name = "Channel", number = null, group_key = "g", logo_cipher = null, logo_digest = null,
            provider_stream_id = "1", stream_cipher = null, tvg_id = null, has_catchup = 0L, catchup_mode = null,
            catchup_days = null, catchup_source_cipher = null, headers_cipher = null, adult = 0L, sort_order = 0L, fingerprint = "f", tvg_country = null, tvg_language = null, adult_found = 0L, section = null, is_radio = 0L,
        )
        database.channelQueries.insertImported(sourceId)
    }

    /** How many channels and groups [sourceId] has in the cache. */
    private fun cached(sourceId: String): Pair<Int, Int> =
        database.channelQueries.selectByGroup(sourceId, "g").executeAsList().size to
            database.providerGroupQueries.selectBySource(sourceId).executeAsList().size
}
