package io.github.zimbrel.qorvel.ui.search

import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.guide.Airing
import io.github.zimbrel.qorvel.ui.guide.ProgrammeKind
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** What a text finds in a real list and a real guide, on a local server: fictive values only. */
class SearchFindsTest {
    private val now = Instant.parse("2026-12-23T19:47:00Z")
    private val asked = CopyOnWriteArrayList<String>()
    private val server = MockWebServer()
    private val support = TestAppData(object : Clock { override fun now() = now })
    private val data get() = support.data

    @BeforeTest
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request.url.encodedPath
                return MockResponse.Builder().body(if (request.url.encodedPath.endsWith(".xml")) GUIDE else LIST).build()
            }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun imported(): Pair<SearchSource, SearchedList> {
        val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
        data.importer.await().import(source)
        val guide = data.guides.await().add(server.url("/g.xml").toString())
        data.guides.await().link(source, guide, GuideOrigin.MANUAL)
        data.guideImporter.await().import(guide)
        val search = SearchSource(data, "en")
        return search to search.lists.first { it != null && it.list.groups.isNotEmpty() }!!
    }

    private fun SearchedList.names(finds: Finds?) = finds?.channels?.map { list.channels.getValue(it).name }

    private fun Finds?.titles() = this?.programmes?.map { it.programme.title }

    @Test
    fun channelsAndProgrammesAreFoundByTheBeginningsOfTheirWords() = test {
        val (search, lists) = imported()
        assertEquals(listOf("Alpha Éveil"), lists.names(search.find("evei", lists)), "without its accent")
        assertEquals(listOf("Evening News", "Evening Film"), search.find("evening", lists).titles())
        assertTrue(assertNotNull(search.find("zzz", lists)).isEmpty)
    }

    @Test
    fun oneLetterIsTooShort() = test {
        val (search, lists) = imported()
        assertNull(search.find(" a ", lists))
        assertNull(search.find("", lists))
    }

    @Test
    fun nothingAdultIsFoundNeitherTheChannelNorItsProgrammes() = test {
        val (search, lists) = imported()
        for (text in listOf("night", "xxx", "secret")) {
            val finds = assertNotNull(search.find(text, lists))
            assertTrue(finds.isEmpty, "$text finds ${lists.names(finds)} ${finds.titles()}")
        }
    }

    @Test
    fun searchingAsksNoProvider() = test {
        val (search, lists) = imported()
        val before = asked.toList()
        listOf("ev", "eve", "evening", "alpha").forEach { search.find(it, lists) }
        delay(500)
        assertEquals(before, asked.toList())
    }

    @Test
    fun whatIsFoundIsShownInPartsThatFollowTheClock() = test {
        val (search, lists) = imported()
        val finds = assertNotNull(search.find("evening", lists))
        fun titles(at: Instant) = finds.partsAt(lists.list, at).mapValues { (_, found) -> found.map { it.programme.title } }
        assertEquals(mapOf(ProgrammeKind.ON_AIR to listOf("Evening News"), ProgrammeKind.TO_COME to listOf("Evening Film")), titles(now))
        assertEquals(mapOf(ProgrammeKind.ON_AIR to listOf("Evening Film")), titles(Instant.parse("2026-12-23T21:00:00Z")).filterKeys { it != ProgrammeKind.REPLAYABLE })
    }

    @Test
    fun backPutsTheSheetAwayThenLeaves() = test {
        val (search, lists) = imported()
        val held = HeldSearch()
        val airing: Airing = search.find("evening", lists)!!.programmes.first()
        held.chosen = airing
        assertFalse(held.back())
        assertNull(held.chosen)
        assertTrue(held.back())
    }

    private companion object {
        val LIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="alpha.invalid" group-title="Sport",Alpha Éveil
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/2
            #EXTINF:-1 tvg-id="night.invalid" group-title="XXX Night",Night
            http://s.invalid/3
            #EXTINF:-1 tvg-id="night.invalid" group-title="Sport",Night XXX HD
            http://s.invalid/4
        """.trimIndent() + "\n"
        val GUIDE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="alpha.invalid"><display-name>Alpha</display-name></channel>
              <channel id="night.invalid"><display-name>Night</display-name></channel>
              <programme start="20261223193000 +0000" stop="20261223203000 +0000" channel="alpha.invalid"><title>Evening News</title></programme>
              <programme start="20261223203000 +0000" stop="20261223223000 +0000" channel="alpha.invalid"><title>Evening Film</title></programme>
              <programme start="20261223193000 +0000" stop="20261223223000 +0000" channel="night.invalid"><title>Evening Secret</title></programme>
            </tv>
        """.trimIndent()
    }
}
