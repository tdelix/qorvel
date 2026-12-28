package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.GuideMatch
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod.NAME
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod.TVG_ID
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The guide kept for each channel and the channels left without one. Fictive values only. */
class EpgMatchStoreTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val sources = SourceStore(database, FixedClock(FIXED_INSTANT))
    private val store = EpgMatchStore(database, io)
    private val guides = GuideStore(database, vault, store, FixedClock(FIXED_INSTANT), io)
    private val channels = ChannelStore(database, vault, io)

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private suspend fun addSource(vararg list: ReadChannel): String {
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        import(id, *list)
        return id
    }

    private suspend fun import(source: String, vararg list: ReadChannel) =
        channels.replaceCache(source, listOf(ReadCategory("fr", "FR| TNT", 0)), list.toList())

    private fun channel(key: String, name: String, tvgId: String? = null, group: String? = null) =
        ReadChannel(key = key, name = name, tvgId = tvgId, groupKey = group, stream = StreamRef.ProviderId(key))

    /** A guide linked to [users], with one channel per pair of [content]: identifier, names one per line. */
    private suspend fun addGuide(vararg users: String, content: List<Pair<String, String>>): String {
        val id = guides.add("http://example.invalid/guide.xml")
        users.forEach { assertTrue(guides.link(it, id, GuideOrigin.MANUAL)) }
        content.forEach { (xmltvId, names) ->
            driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('$id', '$xmltvId', '$names')", 0)
        }
        return id
    }

    @Test
    fun eachChannelKeepsItsGuideOrIsLeftToMatch() = test {
        val source = addSource(
            channel("5", "Unknown"),
            channel("4", "TF1", group = "fr"),
            channel("3", "Une", tvgId = "laune.BE"),
            channel("2", "Arte", group = "missing"),
            channel("1", "Nothing"),
        )
        val guide = addGuide(source, content = listOf("TF1.fr" to "1\nTF1", "LaUne.be" to "La Une", "193" to "ARTE"))

        store.rematch(source)

        assertEquals(
            mapOf(
                "4" to GuideMatch(guide, "TF1.fr", NAME, 100),
                "3" to GuideMatch(guide, "LaUne.be", TVG_ID, 100),
                "2" to GuideMatch(guide, "193", NAME, 95),
            ),
            store.matches(source),
        )
        assertEquals(listOf(UnmatchedChannel("5", "Unknown"), UnmatchedChannel("1", "Nothing")), store.toMatch(source))

        driver.execute(null, "UPDATE channel SET removed_at = 1 WHERE key = '5'", 0)
        assertEquals(listOf("1"), store.toMatch(source).map { it.key }, "a channel the provider dropped")
    }

    @Test
    fun onlyTheGuidesOfTheSourceAreSearched() = test {
        val (a, b) = addSource(channel("1", "TF1", tvgId = "TF1.fr")) to addSource(channel("1", "TF1", tvgId = "TF1.fr"))
        val ofA = addGuide(a, content = listOf("TF1.fr" to "TF1"))
        addGuide(b, content = listOf("Arte.fr" to "Arte"))

        store.rematch(a)
        store.rematch(b)

        assertEquals(listOf(ofA), store.matches(a).values.map { it.guideId })
        assertEquals(emptyMap(), store.matches(b))
        assertEquals(listOf("1"), store.toMatch(b).map { it.key })
    }

    @Test
    fun theGuideAddedFirstIsTakenFirst() = test {
        val source = addSource(channel("1", "TF1", tvgId = "TF1.fr"))
        val first = addGuide(content = listOf("TF1.fr" to "TF1"))
        addGuide(source, content = listOf("TF1.fr" to "TF1"))
        guides.link(source, first, GuideOrigin.ANNOUNCED)

        store.rematch(source)

        assertEquals(first, store.matches(source).getValue("1").guideId)
    }

    @Test
    fun matchingAgainReplacesWhatWasKept() = test {
        val source = addSource(channel("1", "TF1"), channel("2", "Arte"))
        val guide = addGuide(source, content = listOf("TF1.fr" to "TF1"))
        store.rematch(source)
        driver.execute(null, "UPDATE epg_channel SET xmltv_id = 'Arte.fr', display_names = 'Arte'", 0)

        store.rematch(source)

        assertEquals(mapOf("2" to GuideMatch(guide, "Arte.fr", NAME, 95)), store.matches(source))
        assertEquals(listOf("1"), store.toMatch(source).map { it.key })
    }

    @Test
    fun nothingIsLeftToMatchBeforeAGuideIsImported() = test {
        val source = addSource(channel("1", "TF1"))
        addGuide(content = listOf("TF1.fr" to "TF1"))
        store.rematch(source)
        assertEquals(emptyList(), store.toMatch(source), "no guide linked")

        addGuide(source, content = emptyList())
        store.rematch(source)
        assertEquals(emptyList(), store.toMatch(source), "a guide not imported yet")
    }

    @Test
    fun aMatchOutlivesAnImportOfItsSourceAndNothingElse() = test {
        val list = arrayOf(channel("1", "TF1"), channel("2", "Arte"))
        val (a, b) = addSource(*list) to addSource(*list)
        val tf1 = addGuide(a, b, content = listOf("TF1.fr" to "TF1"))
        val arte = addGuide(a, b, content = listOf("Arte.fr" to "Arte"))
        listOf(a, b).forEach { store.rematch(it) }
        val both = mapOf("1" to tf1, "2" to arte)

        import(a, *list)
        assertEquals(both, store.matches(a).mapValues { it.value.guideId })

        guides.unlink(a, tf1)
        assertEquals(mapOf("2" to arte), store.matches(a).mapValues { it.value.guideId })
        assertEquals(both, store.matches(b).mapValues { it.value.guideId }, "another source")

        guides.delete(arte)
        assertEquals(emptyMap(), store.matches(a))
        assertEquals(mapOf("1" to tf1), store.matches(b).mapValues { it.value.guideId })

        guides.link(a, tf1, GuideOrigin.MANUAL)
        store.rematch(a)
        sources.delete(b)
        assertEquals(emptyMap(), store.matches(b))
        assertEquals(mapOf("1" to tf1), store.matches(a).mapValues { it.value.guideId }, "another source")
    }

    /** Nobody has to remember it: a lost match may go to another guide, a new link gives some. */
    @Test
    fun aLinkMadeOrLostMatchesTheSourceAgain() = test {
        val source = addSource(channel("1", "TF1", tvgId = "TF1.fr"))
        val first = addGuide(content = listOf("TF1.fr" to "TF1"))
        val second = addGuide(content = listOf("TF1.fr" to "TF1"))

        guides.link(source, first, GuideOrigin.MANUAL)
        assertEquals(listOf(first), store.matches(source).values.map { it.guideId })
        guides.link(source, second, GuideOrigin.MANUAL)

        guides.unlink(source, first)
        assertEquals(listOf(second), store.matches(source).values.map { it.guideId })

        guides.link(source, first, GuideOrigin.MANUAL)
        assertEquals(listOf(first), store.matches(source).values.map { it.guideId })
        guides.delete(first)
        assertEquals(listOf(second), store.matches(source).values.map { it.guideId })
    }

    /** Nothing would match the source again before its next import. */
    @Test
    fun aChangeOfLinkCancelledOnceWrittenStillMatchesTheSource() = test {
        val source = addSource(channel("1", "TF1", tvgId = "TF1.fr"))
        val guide = addGuide(content = listOf("TF1.fr" to "TF1"))
        var linking: Job? = null
        driver.beforeTransaction = { linking?.cancel() }

        linking = launch { guides.link(source, guide, GuideOrigin.MANUAL) }
        linking.join()

        assertEquals(1, guides.guidesOf(source).size)
        assertEquals(listOf(guide), store.matches(source).values.map { it.guideId })
    }

    /** The matching holds no transaction: the source, its link or the guide may go while it runs. */
    @Test
    fun aLinkLostDuringTheMatchingKeepsNoMatch() = test {
        val source = addSource(channel("1", "TF1", tvgId = "TF1.fr"))
        addGuide(source, content = listOf("TF1.fr" to "TF1"))
        driver.beforeTransaction = {
            driver.beforeTransaction = null
            sources.delete(source)
        }

        store.rematch(source)

        assertEquals(emptyMap(), store.matches(source))
    }

    @Test
    fun noStatementScansAGrowingTable() = test {
        val source = addSource(channel("1", "TF1"), channel("2", "Nothing"))
        val guide = addGuide(source, content = listOf("TF1.fr" to "TF1"))
        driver.statements.clear()
        store.rematch(source)
        store.matches(source)
        store.toMatch(source)
        guides.unlink(source, guide)
        guides.delete(guide)
        sources.delete(source)

        val statements = driver.statements.filterNot { it in OVERLAY_SCANS }
        listOf("source_id", "epg_source_id").forEach { column ->
            assertTrue(statements.any { it.endsWith("DELETE FROM epg_match WHERE $column = ?") }, "no match deleted by $column")
        }
        statements.forEach { sql ->
            val plan = driver.planOf(sql)
            assertFalse(plan.any { it.contains(FULL_SCAN) }, "$sql\n$plan")
        }
    }
}
