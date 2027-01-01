package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.SecretVault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/** The guides, their links to the sources and the tables of their content. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class GuideStoreTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val sources = SourceStore(database, FixedClock(FIXED_INSTANT))
    private val store = guideStore(sessionVault())

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private fun sessionVault(): SecretVault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)

    private fun guideStore(vault: SecretVault) = GuideStore(database, vault, EpgMatchStore(database, io), FixedClock(FIXED_INSTANT), io)

    private fun addSource(name: String) = sources.add(SourceType.M3U, name, SourceAddress("example.invalid"))

    @Test
    fun aGuideReadsBackWithWhatTheUserSet() = test {
        val first = store.add(URL, offsetMinutes = -60, refreshIntervalMs = 6 * HOUR_MS)
        val second = store.add(OTHER_URL)

        val guide = assertNotNull(store.get(first))
        assertEquals(URL, guide.url)
        assertEquals(-60, guide.offsetMinutes)
        assertEquals(6 * HOUR_MS, guide.refreshIntervalMs)
        assertNull(guide.etag)
        assertNull(guide.lastRefreshedAt)

        val all = store.all()
        assertEquals(listOf(first to URL, second to OTHER_URL), all.map { it.id to it.url }, "in the order they were added")
        assertEquals(0, all.last().offsetMinutes)
        assertEquals(12 * HOUR_MS, all.last().refreshIntervalMs)
        assertNull(store.get("no-such-guide"))
    }

    @Test
    fun guidesOfOneMillisecondKeepTheOrderTheyWereAddedInWhichTheirDatesTell() = test {
        val source = addSource("One")
        val ids = List(4) { if (it % 2 == 0) store.add("$URL&n=$it") else assertNotNull(store.addAnnounced(source, "$URL&n=$it")) }

        assertEquals(ids, store.all().map { it.id })
        assertEquals(List(4) { "${FIXED_INSTANT.toEpochMilliseconds() + it}" }, rows("SELECT created_at FROM epg_source ORDER BY created_at").map { it.single() })
    }

    @Test
    fun noColumnHoldsTheAddressInClear() = test {
        val id = store.add(URL)

        val row = rows("SELECT * FROM epg_source").single()
        assertEquals(id, row.first(), "the scan reads nothing")
        row.forEach { cell -> listOf("fictive-user", "fictive-pass", "xmltv.php").forEach { assertFalse(it in cell.orEmpty()) } }
        val printed = store.get(id).toString()
        assertTrue(id in printed)
        assertFalse("example.invalid" in printed)
    }

    @Test
    fun theHostAloneIsKeptInClearAndNeverACredential() = test {
        val hosts = listOf(
            "http://example.invalid:8080?password=fictive-pass" to "example.invalid:8080",
            "https://example.invalid#fictive-pass" to "example.invalid",
            "http://fictive-user:fictive-pass@example.invalid/guide.xml" to null,
        )
        hosts.forEach { (url, host) -> assertEquals(host, store.get(store.add(url))!!.host) }
    }

    @Test
    fun anAddressThatCannotBeStoredIsRefusedBeforeAnythingIsWritten() = test {
        val tooLong = "http://example.invalid/" + "a".repeat(ChannelLimits.MAX_ADDRESS_LENGTH)
        val id = store.add(URL)
        listOf("", " ", tooLong, "fictive-pass", "file:///data/fictive.xml", "http://").forEach { url ->
            val failure = assertFailsWith<IllegalArgumentException> { store.add(url) }
            assertFalse("example.invalid" in failure.message.orEmpty(), "the message quotes the address")
            assertFailsWith<IllegalArgumentException> { store.update(id, 30, HOUR_MS, newUrl = url) }
        }
        assertEquals(listOf(URL to 0), store.all().map { it.url to it.offsetMinutes })
    }

    /** Another offset has the guide downloaded again before long: the content stays, but the same file would now give other programmes. */
    @Test
    fun onlyANewAddressForgetsTheLastFetch() = test {
        val source = addSource("Fictive")
        val id = store.add(URL)
        val untouched = store.add(OTHER_URL)
        store.link(source, id, GuideOrigin.MANUAL)
        driver.execute(null, "UPDATE epg_source SET etag = 'e', last_modified = 'm', last_checked_at = 1, last_refreshed_at = 2", 0)

        store.update(id, offsetMinutes = 30, refreshIntervalMs = HOUR_MS)
        val sameAddress = store.get(id)!!
        assertEquals(listOf<Any?>(URL, 30, HOUR_MS), listOf(sameAddress.url, sameAddress.offsetMinutes, sameAddress.refreshIntervalMs))
        assertEquals(listOf<Any?>(null, null, 1L, null), sameAddress.lastFetch())

        store.update(id, offsetMinutes = 30, refreshIntervalMs = HOUR_MS, newUrl = NEW_URL)
        val newAddress = store.get(id)!!
        assertEquals("moved.invalid", newAddress.host)
        assertEquals(listOf<Any?>(NEW_URL, 30, HOUR_MS), listOf(newAddress.url, newAddress.offsetMinutes, newAddress.refreshIntervalMs))
        assertEquals(listOf<Any?>(null, null, null, null), newAddress.lastFetch())
        assertEquals(listOf(source), store.sourcesUsing(id).map { it.sourceId })
        assertEquals(listOf<Any?>("e", "m", 1L, 2L), store.get(untouched)!!.lastFetch(), "another guide")
    }

    @Test
    fun aGuideServesSeveralSourcesAndASourceSeveralGuides() = test {
        val (a, b) = addSource("A") to addSource("B")
        val shared = store.add(URL)
        val own = store.add(OTHER_URL)
        assertTrue(store.link(a, shared, GuideOrigin.ANNOUNCED))
        assertTrue(store.link(b, shared, GuideOrigin.MANUAL))
        assertTrue(store.link(a, own, GuideOrigin.MANUAL))

        assertEquals(
            setOf(GuideLink(a, shared, GuideOrigin.ANNOUNCED), GuideLink(b, shared, GuideOrigin.MANUAL)),
            store.sourcesUsing(shared).toSet(),
        )
        assertEquals(setOf(shared, own), store.guidesOf(a).map { it.guideId }.toSet())

        assertTrue(store.link(a, shared, GuideOrigin.MANUAL))
        assertEquals(2, store.sourcesUsing(shared).size, "linked again, one row still")
        assertEquals(setOf(GuideOrigin.MANUAL), store.sourcesUsing(shared).map { it.origin }.toSet())

        store.unlink(a, shared)
        assertEquals(listOf(b), store.sourcesUsing(shared).map { it.sourceId })
        assertEquals(listOf(own), store.guidesOf(a).map { it.guideId })
    }

    @Test
    fun aLinkNeedsItsSourceAndItsGuide() = test {
        val source = addSource("Fictive")
        val guide = store.add(URL)

        assertFalse(store.link("deleted", guide, GuideOrigin.MANUAL))
        assertFalse(store.link(source, "deleted", GuideOrigin.MANUAL))
        assertEquals(emptyList(), rows("SELECT * FROM source_epg"))
    }

    @Test
    fun deletingAGuideDeletesItsLinksAndLeavesItsContentToThePurge() = test {
        val source = addSource("Fictive")
        val (deleted, kept) = listOf(store.add(URL), store.add(OTHER_URL)).onEachIndexed { index, guide ->
            store.link(source, guide, GuideOrigin.MANUAL)
            // The same xmltv_id in both guides.
            fill(guide, channelId = index + 1)
        }

        store.delete(deleted)

        assertNull(store.get(deleted))
        assertEquals(listOf(kept), store.guidesOf(source).map { it.guideId })
        assertEquals(listOf(listOf("2", kept)), rows("SELECT id, epg_source_id FROM epg_channel WHERE epg_source_id IN (SELECT id FROM epg_source)"))

        GuideContentStore(database, io).purgeOrphans()

        assertEquals(listOf(listOf("2", kept)), rows("SELECT id, epg_source_id FROM epg_channel"))
        assertEquals(listOf(listOf("20"), listOf("21")), rows("SELECT id FROM programme ORDER BY id"))
        assertEquals(
            listOf(listOf("20", "en"), listOf("20", "fr"), listOf("21", "")),
            rows("SELECT programme_id, lang FROM programme_text ORDER BY programme_id, lang"),
        )
    }

    @Test
    fun deletingASourceDeletesItsLinksAndKeepsTheGuidesOfTheUser() = test {
        val (deleted, kept) = addSource("A") to addSource("B")
        val guide = store.add(URL)
        store.link(deleted, guide, GuideOrigin.ANNOUNCED)
        store.link(kept, guide, GuideOrigin.MANUAL)

        sources.delete(deleted)

        assertEquals(listOf(kept), store.sourcesUsing(guide).map { it.sourceId })
        assertEquals(URL, store.get(guide)?.url)
    }

    /** What a source announced goes with it, what the user added stays. */
    @Test
    fun anAnnouncedGuideGoesWithTheLastSourceItServes() = test {
        val (announcer, other) = addSource("A") to addSource("B")
        val alone = assertNotNull(store.addAnnounced(announcer, URL))
        val shared = assertNotNull(store.addAnnounced(announcer, OTHER_URL))
        store.link(other, shared, GuideOrigin.MANUAL)
        fill(alone, channelId = 1)
        driver.execute(
            null,
            "INSERT INTO epg_match (source_id, channel_key, epg_source_id, xmltv_id, method, score) " +
                "VALUES ('$announcer', '1', '$alone', 'one.example', 'TVG_ID', 100)",
            0,
        )
        assertEquals(announcer, store.get(alone)?.announcedBy)

        sources.delete(announcer)

        assertNull(store.get(alone))
        assertEquals(emptyList(), rows("SELECT * FROM epg_match"))
        assertEquals(listOf(shared), store.all().map { it.id }, "it still serves another source")

        sources.delete(other)
        assertEquals(emptyList(), store.all())
        assertEquals(emptyList(), rows("SELECT * FROM source_epg"))
    }

    @Test
    fun aGuideTheUserAddedStaysEvenWhenASourceAnnouncesItToo() = test {
        val source = addSource("A")
        val added = store.add(URL)
        store.link(source, added, GuideOrigin.ANNOUNCED)
        val typedAgain = assertNotNull(store.addAnnounced(source, OTHER_URL))
        store.update(typedAgain, offsetMinutes = 0, refreshIntervalMs = HOUR_MS, newUrl = NEW_URL)

        sources.delete(source)

        assertEquals(listOf(added, typedAgain), store.all().map { it.id })
    }

    @Test
    fun anAnnouncedGuideTheUserUnlinkedGoesWithItsSourceOnly() = test {
        val (announcer, other) = addSource("A") to addSource("B")
        val guide = assertNotNull(store.addAnnounced(announcer, URL))
        store.update(guide, offsetMinutes = 30, refreshIntervalMs = HOUR_MS)
        store.unlink(announcer, guide)

        sources.delete(other)
        assertEquals(listOf(guide), store.all().map { it.id })
        sources.delete(announcer)
        assertEquals(emptyList(), store.all())

        // Unlinked after its announcer is gone: the next deletion takes it.
        val (gone, last) = addSource("A") to addSource("B")
        val shared = assertNotNull(store.addAnnounced(gone, URL))
        store.link(last, shared, GuideOrigin.ANNOUNCED)
        sources.delete(gone)
        store.unlink(last, shared)
        sources.delete(last)
        assertEquals(emptyList(), store.all())
    }

    @Test
    fun aGuideIsNotAddedForASourceDeletedMeanwhile() = test {
        assertNull(store.addAnnounced("deleted", URL))
        assertEquals(emptyList(), store.all())
    }

    @Test
    fun aGuideWhoseAddressNoLongerDecryptsKeepsTheRest() = test {
        val source = addSource("Fictive")
        val lost = store.add(URL, offsetMinutes = 60)
        store.link(source, lost, GuideOrigin.MANUAL)

        val restarted = guideStore(sessionVault())
        val readable = restarted.add(OTHER_URL)

        assertEquals(listOf(lost to null, readable to OTHER_URL), restarted.all().map { it.id to it.url })
        assertEquals("example.invalid" to 60, restarted.get(lost)?.let { it.host to it.offsetMinutes })
        assertEquals(listOf(lost), restarted.guidesOf(source).map { it.guideId })

        restarted.update(lost, offsetMinutes = 60, refreshIntervalMs = HOUR_MS)
        assertNull(restarted.get(lost)?.url, "still to be asked again")
        restarted.update(lost, offsetMinutes = 60, refreshIntervalMs = HOUR_MS, newUrl = URL)
        assertEquals(URL, restarted.get(lost)?.url)
    }

    @Test
    fun aCancelledReadIsNotAnUnreadableAddress() = test {
        val id = store.add(URL)
        val cancelled = guideStore(object : SecretVault by sessionVault() {
            override suspend fun decrypt(cipher: ByteArray): String = throw CancellationException("cancelled")
        })

        assertFailsWith<CancellationException> { cancelled.get(id) }
        assertFailsWith<CancellationException> { cancelled.all() }
    }

    @Test
    fun noStatementOfTheStoreScansAGrowingTable() = test {
        val source = addSource("Fictive")
        val guide = store.add(URL)
        driver.statements.clear()
        store.link(source, guide, GuideOrigin.MANUAL)
        store.guidesOf(source)
        store.sourcesUsing(guide)
        store.unlink(source, guide)
        store.delete(guide)
        sources.delete(source)

        val statements = driver.statements.filterNot { it in OVERLAY_SCANS }
        assertTrue(statements.any { "DELETE FROM source_epg" in it }, "nothing was deleted")
        statements.forEach { sql ->
            val plan = planOf(sql)
            assertFalse(plan.any { it.contains(FULL_SCAN) }, "$sql\n$plan")
        }
    }

    /** Each import reads it: one read of an index for each channel, however long the guide. */
    @Test
    fun theEndOfAGuideIsReadWithoutGoingThroughIt() = test {
        val guide = store.add(URL)
        driver.statements.clear()

        GuideContentStore(database, io).keepEnd(guide, FIXED_INSTANT)

        val plan = planOf(driver.statements.single { "epg_match" in it })
        assertTrue(plan.any { it.contains(Regex("""epg_match USING .*INDEX epg_match_by_guide \(epg_source_id=\?""")) }, "$plan")
        assertTrue(plan.any { it.contains(Regex("""programme USING .*INDEX \S+ \(epg_channel_id=\? AND start=\?\)""")) }, "$plan")
        assertFalse(plan.any { it.contains(FULL_SCAN) }, "$plan")
    }

    /** The reads a guide grid needs: what overlaps a window, and the programme before it. */
    @Test
    fun aWindowOfTheGuideIsReadThroughTheUniqueKeys() = test {
        val guide = store.add(URL)
        fill(guide, channelId = 1)
        val ofChannel = "SELECT programme.start, programme_text.title FROM epg_channel " +
            "JOIN programme ON programme.epg_channel_id = epg_channel.id " +
            "LEFT JOIN programme_text ON programme_text.programme_id = programme.id AND programme_text.lang = 'fr' " +
            "WHERE epg_channel.epg_source_id = '$guide' AND epg_channel.xmltv_id = 'one.example' AND programme.start < 1500"
        val window = "$ofChannel AND programme.stop > 1200 ORDER BY programme.start"
        val previous = "$ofChannel ORDER BY programme.start DESC LIMIT 1"

        listOf(window, previous).forEach { sql ->
            assertEquals(listOf(listOf("1000", "Titre")), rows(sql))
            val plan = planOf(sql)
            assertTrue(plan.any { it.contains(Regex("""epg_channel USING .*INDEX \S+ \(epg_source_id=\? AND xmltv_id=\?\)""")) }, "$plan")
            assertTrue(plan.any { it.contains(Regex("""programme USING .*INDEX \S+ \(epg_channel_id=\? AND start<\?\)""")) }, "$plan")
            assertFalse(plan.any { it.contains(FULL_SCAN) || "TEMP B-TREE" in it }, "$plan")
        }
    }

    /** A guide goes in many ways: its tasks follow this list alone. */
    @Test
    fun onlyTheGuidesOfASourceArePlannedHoweverTheyComeOrGo() = test {
        val source = addSource("First")
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { store.observePlans().collect { plans -> seen += plans.map { it.id } } }
        suspend fun planned(): List<String> {
            runCurrent()
            return seen.last()
        }

        val kept = store.add(URL)
        assertEquals(emptyList(), planned())
        store.link(source, kept, GuideOrigin.MANUAL)
        assertEquals(listOf(kept), planned())
        val announced = assertNotNull(store.addAnnounced(source, OTHER_URL))
        assertEquals(listOf(kept, announced), planned())
        store.unlink(source, kept)
        assertEquals(listOf(announced), planned())
        store.link(source, kept, GuideOrigin.MANUAL)
        assertEquals(listOf(kept, announced), planned())
        sources.delete(source)
        assertEquals(emptyList(), planned())

        store.link(addSource("Second"), kept, GuideOrigin.MANUAL)
        store.delete(kept)
        assertEquals(emptyList(), planned())
    }

    @Test
    fun theIntervalOfAGuideIsThatOfItsPlan() = test {
        val guide = store.add(URL)
        store.link(addSource("Any"), guide, GuideOrigin.MANUAL)

        assertEquals(12.hours, store.plans().single().interval)
        store.update(guide, 0, HOUR_MS)
        assertEquals(6.hours, store.plans().single().interval)
    }

    @Test
    fun aNewAddressForgetsTheFailures() = test {
        val guide = store.add(URL)
        store.link(addSource("Any"), guide, GuideOrigin.MANUAL)
        driver.execute(null, "UPDATE epg_source SET last_checked_at = ${FIXED_INSTANT.toEpochMilliseconds()}, failures = 9", 0)
        assertEquals(FIXED_INSTANT + 12.hours, store.plans().single().dueAt(FIXED_INSTANT))

        store.update(guide, 0, 12 * HOUR_MS, NEW_URL)

        assertEquals(FIXED_INSTANT, store.plans().single().dueAt(FIXED_INSTANT))
    }

    /** One channel (`one.example`) and two programmes, `<channelId>0` with two languages and `<channelId>1` without any. */
    private fun fill(guide: String, channelId: Int) {
        listOf(
            "INSERT INTO epg_channel (id, epg_source_id, xmltv_id, display_names) VALUES ($channelId, '$guide', 'one.example', 'One')",
            "INSERT INTO programme (id, epg_channel_id, start, stop) VALUES (${channelId}0, $channelId, 1000, 2000)",
            "INSERT INTO programme (id, epg_channel_id, start) VALUES (${channelId}1, $channelId, 2000)",
            "INSERT INTO programme_text (programme_id, lang, title) VALUES (${channelId}0, 'fr', 'Titre')",
            "INSERT INTO programme_text (programme_id, lang, title) VALUES (${channelId}0, 'en', 'Title')",
            "INSERT INTO programme_text (programme_id, lang, title) VALUES (${channelId}1, '', 'Untold')",
        ).forEach { driver.execute(null, it, 0) }
    }

    private fun Guide.lastFetch(): List<Any?> = listOf(etag, lastModified, lastCheckedAt, lastRefreshedAt)

    private fun planOf(sql: String): List<String> = driver.planOf(sql)

    private fun rows(sql: String): List<List<String?>> = driver.rows(sql)

    private companion object {
        const val HOUR_MS = 3_600_000L
        const val URL = "http://example.invalid/xmltv.php?username=fictive-user&password=fictive-pass"
        const val OTHER_URL = "http://example.invalid/other.xml.gz"
        const val NEW_URL = "http://moved.invalid/guide.xml"
    }
}
