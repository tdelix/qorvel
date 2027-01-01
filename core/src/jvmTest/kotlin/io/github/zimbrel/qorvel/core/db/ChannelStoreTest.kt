package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.classify.ChannelDatabase
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.CatchupMode
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.m3u.m3uReplayUrl
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ChannelStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val store = ChannelStore(database, vault, io)
    private val sourceId = SourceStore(database, FixedClock(FIXED_INSTANT)).add(SourceType.M3U, "Fictive", SourceAddress("example.invalid"))

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    @Test
    fun m3uChannelReadsBackEqual() = test {
        store.replaceCache(sourceId, channels = listOf(M3U_CHANNEL))

        assertEquals(listOf(M3U_CHANNEL), store.channelsInGroup(sourceId, "news").readable())
    }

    @Test
    fun namesComeInDeliveryOrderWithTheirGroupWithoutTheVault() = test {
        val ungrouped = XTREAM_CHANNEL.copy(key = "x2", name = "Ungrouped", number = 1, groupKey = null)
        store.replaceCache(sourceId, listOf(ReadCategory("news", "All the news", 0)), listOf(XTREAM_CHANNEL, M3U_CHANNEL, ungrouped))

        // Another key: whatever this store reads without failing was not decrypted.
        val other = ChannelStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), io)

        val expected = listOf(XTREAM_CHANNEL.key to null, M3U_CHANNEL.key to "All the news", "x2" to null)
        val names = other.names(sourceId)
        assertEquals(expected, names.map { it.key to it.group })
        assertEquals(listOf(XTREAM_CHANNEL.name, M3U_CHANNEL.name, "Ungrouped"), names.map { it.name })
        assertEquals(listOf(XTREAM_CHANNEL.number, M3U_CHANNEL.number, 1), names.map { it.number })
        assertEquals(listOf(XTREAM_CHANNEL, M3U_CHANNEL, ungrouped).map { it.catchup?.days }, names.map { it.replayDays })
        assertEquals(listOf(XTREAM_CHANNEL, M3U_CHANNEL, ungrouped).map { it.catchup != null }, names.map { it.hasReplay })
    }

    /** As soon as it is imported, as for the provider and the name: the classification may wait for hours. */
    @Test
    fun aChannelTheChannelDatabaseSaysAdultIsAdultFromItsImport() = test {
        val base = ChannelDatabase.read(
            "id,name,alt_names,country,categories,is_nsfw\nNight.de,Night,,DE,xxx;movies,\nLate.de,Late,,DE,,1\nDay.de,Day,,DE,news,\n",
            "id,country,theme,adult\n",
            "",
            ClassifyDictionaries.bundled,
        )
        val store = ChannelStore(database, vault, io, channelDatabase = { base })
        val channels = listOf(
            XTREAM_CHANNEL.copy(key = "category", name = "Some", tvgId = "Night.de"),
            XTREAM_CHANNEL.copy(key = "flag", name = "DE| Late"),
            XTREAM_CHANNEL.copy(key = "day", name = "Day", tvgId = "Day.de"),
        )
        store.replaceCache(sourceId, channels = channels)

        val adults = driver.executeQuery(null, "SELECT key FROM channel WHERE adult_found = 1 ORDER BY key", { cursor ->
            QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(0)) })
        }, 0).value
        assertEquals(listOf<String?>("category", "flag"), adults)
    }

    @Test
    fun aReplayIsWrittenFromTheTemplateAsDecrypted() = test {
        val channel = M3U_CHANNEL.copy(catchup = Catchup(CatchupMode.DEFAULT, 3, CATCHUP_TEMPLATE))
        store.replaceCache(sourceId, channels = listOf(channel))

        val catchup = assertNotNull(assertIs<CacheRead.Readable<ReadChannel?>>(store.channel(sourceId, channel.key)).value?.catchup)
        val slot = ReplaySlot(Instant.fromEpochSeconds(1_000), Instant.fromEpochSeconds(4_600))

        assertEquals(
            "http://example.invalid/timeshift/fictive-user/3600/1000/42.ts",
            m3uReplayUrl(STREAM_URL, catchup, slot, now = Instant.fromEpochSeconds(9_000), zone = "UTC")?.url,
        )
    }

    @Test
    fun oneChannelReadsByItsKey() = test {
        store.replaceCache(sourceId, channels = listOf(M3U_CHANNEL, XTREAM_CHANNEL))

        assertEquals(CacheRead.Readable(M3U_CHANNEL), store.channel(sourceId, M3U_CHANNEL.key))
        assertEquals(CacheRead.Readable(null), store.channel(sourceId, "unknown"))
        val other = ChannelStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), io)
        assertEquals(CacheRead.Unreadable, other.channel(sourceId, M3U_CHANNEL.key))
    }

    @Test
    fun xtreamAndStalkerChannelsReadBackEqual() = test {
        val stalker = XTREAM_CHANNEL.copy(key = "s1", name = "Stalker one", catchup = Catchup(), stream = StreamRef.ProviderId("9102"))
        val noCatchup = XTREAM_CHANNEL.copy(key = "x2", name = "Without catch-up", number = 13, catchup = null, stream = StreamRef.ProviderId("2"))
        store.replaceCache(sourceId, channels = listOf(XTREAM_CHANNEL, stalker, noCatchup))

        assertEquals(listOf(XTREAM_CHANNEL, stalker, noCatchup), store.channelsInGroup(sourceId, "sport").readable())
    }

    /** A portal gives an identifier, which no key protects: the channel plays, its logo waits for the next import. */
    @Test
    fun aChannelWhoseLogoAloneIsUnderAFormerKeyStillReads() = test {
        val channel = XTREAM_CHANNEL.copy(logoUrl = LOGO_URL)
        store.replaceCache(sourceId, channels = listOf(channel))
        assertEquals(CacheRead.Readable(channel), store.channel(sourceId, channel.key))

        val other = ChannelStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), io)
        assertEquals(CacheRead.Readable(XTREAM_CHANNEL), other.channel(sourceId, channel.key))
    }

    @Test
    fun rawDatabaseHoldsNoClearAddressCatchupSourceOrHeaderValue() = test {
        store.replaceCache(sourceId, channels = listOf(M3U_CHANNEL))
        val tableColumns = rawRows("PRAGMA table_info(channel)", 2).map { it[1]!!.decodeToString() }
        assertEquals(CHANNEL_COLUMNS, tableColumns, "the scan below must read every column")

        val cells = rawRows("SELECT ${CHANNEL_COLUMNS.joinToString()} FROM channel", CHANNEL_COLUMNS.size).flatten().filterNotNull()
        listOf(STREAM_URL, CATCHUP_TEMPLATE, HEADER_TOKEN, HEADER_AGENT, LOGO_URL).forEach { plain ->
            val bytes = plain.encodeToByteArray()
            assertTrue(cells.none { it.containsSlice(bytes) }, "a clear value is stored")
        }
        val row = rawRow("SELECT stream_cipher, catchup_source_cipher, provider_stream_id, headers_cipher FROM channel", 4)
        assertNotNull(row[0])
        assertNotNull(row[1])
        assertNull(row[2])
        assertNotNull(row[3])
    }

    @Test
    fun xtreamChannelKeepsItsStreamIdInClearAndNoCipher() = test {
        store.replaceCache(sourceId, channels = listOf(XTREAM_CHANNEL))

        val row = rawRow("SELECT stream_cipher, provider_stream_id, headers_cipher FROM channel", 3)
        assertNull(row[0])
        assertEquals("1234", row[1]?.decodeToString())
        assertNull(row[2])
    }

    @Test
    fun sameKeyInTheSameSourceIsReplacedAndCoexistsInAnother() = test {
        val other = SourceStore(database, FixedClock(FIXED_INSTANT)).add(SourceType.XTREAM, "Other", SourceAddress("example.invalid"))
        assertEquals(1, store.replaceCache(sourceId, channels = listOf(XTREAM_CHANNEL, XTREAM_CHANNEL.copy(name = "Renamed"))))
        store.replaceCache(other, channels = listOf(XTREAM_CHANNEL))

        assertEquals(listOf("Renamed"), store.channelsInGroup(sourceId, "sport").readable().map { it.name })
        assertEquals(listOf(XTREAM_CHANNEL), store.channelsInGroup(other, "sport").readable())
        assertEquals(2L, rawRow("SELECT count(*) FROM channel", 1)[0]!!.decodeToString().toLong())
    }

    @Test
    fun aRowWithNoStreamOrWithBothIsRefused() {
        val queries = database.channelImportQueries
        listOf<Pair<String?, ByteArray?>>(null to null, "1" to byteArrayOf(1)).forEach { (id, cipher) ->
            assertFailsWith<Exception> {
                queries.replace(
                    source_id = sourceId, key = "bad", name = "Bad", number = null, group_key = null, logo_cipher = null, logo_digest = null,
                    provider_stream_id = id, stream_cipher = cipher, tvg_id = null, has_catchup = 0L,
                    catchup_mode = null, catchup_days = null, catchup_source_cipher = null, headers_cipher = null,
                    adult = 0L, sort_order = 0L, fingerprint = "f", tvg_country = null, tvg_language = null, adult_found = 0L, section = null, is_radio = 0L,
                )
            }
        }
    }

    @Test
    fun groupReadReturnsOnlyThatGroupInDeliveryOrder() = test {
        val other = SourceStore(database, FixedClock(FIXED_INSTANT)).add(SourceType.XTREAM, "Other", SourceAddress("example.invalid"))
        val c3 = XTREAM_CHANNEL.copy(key = "c3", name = "Charlie", number = 3, stream = StreamRef.ProviderId("3"))
        val c1 = XTREAM_CHANNEL.copy(key = "c1", name = "Bravo", number = 1, stream = StreamRef.ProviderId("1"))
        val noNumberB = XTREAM_CHANNEL.copy(key = "nb", name = "Beta", number = null, stream = StreamRef.ProviderId("5"))
        val noNumberA = XTREAM_CHANNEL.copy(key = "na", name = "Alpha", number = null, stream = StreamRef.ProviderId("6"))
        val ungrouped = XTREAM_CHANNEL.copy(key = "u", groupKey = null, stream = StreamRef.ProviderId("7"))
        val delivered = listOf(noNumberB, c3, ungrouped, noNumberA, c1, c1.copy(key = "otherGroup", groupKey = "news"))
        store.replaceCache(sourceId, channels = delivered)
        store.replaceCache(other, channels = listOf(c1.copy(key = "elsewhere")))

        assertEquals(listOf("nb", "c3", "na", "c1"), store.channelsInGroup(sourceId, "sport").readable().map { it.key })
        assertEquals(listOf("u"), store.channelsInGroup(sourceId, null).readable().map { it.key })
    }

    @Test
    fun groupIndexCoversSourceAndGroupAndServesTheGroupRead() {
        val columns = rawRows("PRAGMA index_info('channel_by_group')", 3).map { it[2]!!.decodeToString() }
        assertEquals(listOf("source_id", "group_key"), columns)

        // The statement of selectByGroup as Channel.sq writes it, its named parameters made literals.
        val selectByGroup = File(System.getProperty("qorvel.sqldelight.dir"), "io/github/zimbrel/qorvel/core/db/Channel.sq")
            .readText().substringAfter("selectByGroup:").substringBefore(";")
            .replace(":source_id", "'x'").replace(":group_key", "'y'")
        val plan = rawRows("EXPLAIN QUERY PLAN $selectByGroup", 4).joinToString { it[3]!!.decodeToString() }
        assertTrue("channel_by_group" in plan, plan)
    }

    @Test
    fun groupsReadBackInDeliveryOrderAndReplaceOnTheSameKey() = test {
        val other = SourceStore(database, FixedClock(FIXED_INSTANT)).add(SourceType.XTREAM, "Other", SourceAddress("example.invalid"))
        store.replaceCache(
            sourceId,
            groups = listOf(ReadCategory("b", "Second", 1), ReadCategory("a", "First", 0), ReadCategory("b", "Second renamed", 1)),
        )
        store.replaceCache(other, groups = listOf(ReadCategory("z", "Elsewhere", 0)))

        assertEquals(
            listOf(ReadCategory("a", "First", 0), ReadCategory("b", "Second renamed", 1)),
            store.groups(sourceId),
        )
        assertEquals(setOf("live"), rawRows("SELECT kind FROM provider_group", 1).map { it[0]!!.decodeToString() }.toSet())
    }

    @Test
    fun encryptedCacheWrittenBeforeAMemoryOnlyRestartReadsAsUnreadable() = test {
        store.replaceCache(sourceId, channels = listOf(M3U_CHANNEL, XTREAM_CHANNEL))
        assertTrue(store.isReadable(sourceId))

        val afterRestart = ChannelStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), io)

        assertFalse(afterRestart.isReadable(sourceId))
        assertIs<CacheRead.Unreadable>(afterRestart.channelsInGroup(sourceId, "news"))
        assertEquals(listOf(XTREAM_CHANNEL), afterRestart.channelsInGroup(sourceId, "sport").readable())
    }

    @Test
    fun theLargestStorableChannelStaysFarUnderACursorWindow() = test {
        // Three bytes per character in UTF-8, the worst case outside surrogate pairs.
        fun text(length: Int) = "\u20AC".repeat(length)
        val other = ChannelLimits.MAX_OTHER_LENGTH / 4
        val largest = ReadChannel(
            key = text(other), name = text(other), groupKey = text(other), tvgId = text(other),
            logoUrl = text(ChannelLimits.MAX_ADDRESS_LENGTH),
            catchup = Catchup(CatchupMode.DEFAULT, 1, text(ChannelLimits.MAX_ADDRESS_LENGTH)),
            headers = mapOf("h" to text(ChannelLimits.MAX_HEADERS_LENGTH - 1)),
            stream = StreamRef.Address(text(ChannelLimits.MAX_ADDRESS_LENGTH)),
        )
        assertEquals(largest, largest.storable())

        store.replaceCache(sourceId, channels = listOf(largest))

        val bytes = rawRows("SELECT ${CHANNEL_COLUMNS.joinToString()} FROM channel", CHANNEL_COLUMNS.size).single().sumOf { it?.size ?: 0 }
        assertTrue(bytes < 512 * 1024, "a row of $bytes bytes")
        assertNull(largest.copy(name = largest.name + "x").storable())
        assertNull(largest.copy(tvgCountry = "x").storable())
        assertNull(largest.copy(tvgLanguage = "x").storable())
        assertNull(largest.copy(stream = StreamRef.Address("x".repeat(ChannelLimits.MAX_ADDRESS_LENGTH + 1))).storable())
        assertNull(largest.copy(catchup = Catchup(source = "x".repeat(ChannelLimits.MAX_ADDRESS_LENGTH + 1))).storable())
        assertNull(largest.copy(headers = mapOf("h" to "x".repeat(ChannelLimits.MAX_HEADERS_LENGTH))).storable())
        assertNull(largest.copy(logoUrl = "x".repeat(ChannelLimits.MAX_ADDRESS_LENGTH + 1)).storable()!!.logoUrl)
    }

    private fun <T> CacheRead<T>.readable(): T = assertIs<CacheRead.Readable<T>>(this).value

    /** The first [columns] cells of every row of [sql], as bytes (SQLite gives text and numbers as text), nulls kept. */
    private fun rawRows(sql: String, columns: Int): List<List<ByteArray?>> = driver.executeQuery(
        identifier = null,
        sql = sql,
        mapper = { cursor ->
            val rows = mutableListOf<List<ByteArray?>>()
            while (cursor.next().value) rows += (0 until columns).map { cursor.getBytes(it) }
            QueryResult.Value(rows)
        },
        parameters = 0,
    ).value

    private fun rawRow(sql: String, columns: Int): List<ByteArray?> = rawRows(sql, columns).single()

    private fun ByteArray.containsSlice(slice: ByteArray): Boolean =
        (0..size - slice.size).any { start -> slice.indices.all { this[start + it] == slice[it] } }

    private companion object {
        const val STREAM_URL = "http://example.invalid/live/fictive-user/fictive-pass/42.ts"
        const val CATCHUP_TEMPLATE = "http://example.invalid/timeshift/fictive-user/{duration}/{utc}/42.ts"
        const val LOGO_URL = "http://logos.example.invalid/fictive-user/fictive-pass/news.png"
        const val HEADER_TOKEN = "fictive-referrer-token"
        const val HEADER_AGENT = "FictiveAgent/1.0"

        /** Every column of `channel`, so that the clear-value scan reads them all. */
        val CHANNEL_COLUMNS = listOf(
            "source_id", "key", "name", "number", "group_key", "logo_cipher", "logo_digest", "provider_stream_id", "stream_cipher",
            "tvg_id", "has_catchup", "catchup_mode", "catchup_days", "catchup_source_cipher", "headers_cipher",
            "adult", "fingerprint", "removed_at", "sort_order", "tvg_country", "tvg_language", "country", "country_origin",
            "theme", "theme_origin", "adult_found", "variant_key", "variant_rank", "variant_quality", "section", "is_radio", "shown_name",
        )

        val M3U_CHANNEL = ReadChannel(
            key = "t:news.example",
            name = "News",
            number = 7,
            groupKey = "news",
            logoUrl = LOGO_URL,
            tvgId = "news.example",
            tvgCountry = "INT;FR",
            tvgLanguage = "French",
            catchup = Catchup(CatchupMode.SHIFT, 3, CATCHUP_TEMPLATE),
            headers = mapOf("http-referrer" to HEADER_TOKEN, "http-user-agent" to HEADER_AGENT),
            stream = StreamRef.Address(STREAM_URL),
            adult = true,
        )

        val XTREAM_CHANNEL = ReadChannel(
            key = "1234",
            name = "Sport",
            number = 12,
            groupKey = "sport",
            stream = StreamRef.ProviderId("1234"),
            catchup = Catchup(days = 2),
        )
    }
}
