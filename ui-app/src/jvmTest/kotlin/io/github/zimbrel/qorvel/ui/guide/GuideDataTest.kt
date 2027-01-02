package io.github.zimbrel.qorvel.ui.guide

import io.github.zimbrel.qorvel.core.db.DayProgrammes
import io.github.zimbrel.qorvel.core.db.GuideDay
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.ui.TestAppData
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** What the guide reads of a real list and a real guide, on a local server: fictive values only. */
class GuideDataTest {
    private val now = Instant.parse("2026-12-23T19:47:00Z")
    private val clock = object : Clock { override fun now() = now }
    private val asked = CopyOnWriteArrayList<String>()
    private val server = MockWebServer()
    private val front = MutableStateFlow(true)
    private val support = TestAppData(clock, front)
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

    private suspend fun imported(): EffectiveList {
        val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
        data.importer.await().import(source)
        val guide = data.guides.await().add(server.url("/g.xml").toString())
        data.guides.await().link(source, guide, GuideOrigin.MANUAL)
        data.guideImporter.await().import(guide)
        return data.effectiveList(ListGrouping.PROVIDER).first { it != null && it.groups.isNotEmpty() }!!
    }

    private fun EffectiveList.named(name: String): Channel = channels.entries.single { it.value.name == name }.key

    private suspend fun rows(vararg channels: Channel): GuideRows = data.guideWindows(flowOf(GuideWindow(channels.toList(), now, now + 2.hours)), "en").first()

    @Test
    fun theProgrammesOfTheChannelsComeWithTheirTitlesAndASheetSaysMore() = test {
        val list = imported()
        val alpha = list.named("Alpha")
        assertEquals(listOf("Evening News", "Night Film"), rows(alpha).rows.single().filter { it.stop > now }.map { it.title })
        val sheet = data.programme(alpha, Instant.parse("2026-12-23T19:30:00Z"), "en")
        assertEquals("What happened today.", sheet?.summary)
        assertEquals(emptyList(), rows(list.named("Mike")).rows.single(), "no guide covers it")
    }

    /** Nothing of it goes to the provider, nor for the days whose programmes never came. */
    @Test
    fun theDaysOfAChannelAreReadWithoutAskingAnyone() = test {
        val list = imported()
        val before = asked.toList()
        val alpha = list.named("Alpha")
        val midnight = Instant.parse("2026-12-23T00:00:00Z")
        suspend fun day(from: Int) = data.programmesOn(alpha, flowOf(GuideDay(midnight + from.days, midnight + (from + 1).days)), "en").first().programmes.map { it.title }
        assertEquals(listOf<String?>("Evening News", "Night Film"), day(0))
        for (away in listOf(-7, -1, 1, 6)) assertEquals(emptyList(), day(away), "$away days from now")
        delay(500)
        assertEquals(before, asked.toList())
    }

    /** A read that fails is tried again after a minute: another day does not wait for it. */
    @Test
    fun aDayThatCannotBeReadIsToldSoAndTheNextOneAskedIsReadAtOnce() = test {
        val alpha = imported().named("Alpha")
        val midnight = Instant.parse("2026-12-23T00:00:00Z")
        val yesterday = GuideDay(midnight - 1.days, midnight)
        val today = GuideDay(midnight, midnight + 1.days)
        val days = MutableStateFlow(yesterday)
        val seen = MutableStateFlow<DayProgrammes?>(null)
        coroutineScope {
            support.refuses = { "AS later" in it }
            val following = launch { data.programmesOn(alpha, days, "en").collect { seen.value = it } }
            assertEquals(DayProgrammes(yesterday, emptyList(), isUnread = true), seen.filterNotNull().first())
            support.refuses = { false }
            days.value = today
            val read = withTimeout(10_000) { seen.filterNotNull().first { it.day == today } }
            assertFalse(read.isUnread)
            assertEquals(listOf<String?>("Evening News", "Night Film"), read.programmes.map { it.title })
            // Another import is read anew: what was known of the former tells nothing of it.
            support.refuses = { "AS later" in it }
            data.guideImporter.await().import(data.guides.await().plans().single().id)
            for (day in listOf(yesterday, today)) {
                days.value = day
                assertTrue(withTimeout(10_000) { seen.filterNotNull().first { it.day == day } }.isUnread, "the one come back to as well")
            }
            following.cancel()
        }
    }

    @Test
    fun theAdultChannelsAreInNoGroupOfTheGuide() = test {
        imported()
        for (grouping in ListGrouping.entries) {
            val list = data.effectiveList(grouping).first { it != null && it.groups.isNotEmpty() }!!
            assertEquals(setOf("Alpha", "Mike"), list.channels.values.map { it.name }.toSet(), "in $grouping")
            assertEquals(2, list.groups.flatMap { it.channels }.distinct().size, "in $grouping")
        }
    }

    @Test
    fun readingTheGuideAsksNoProvider() = test {
        val list = imported()
        val before = asked.toList()
        val alpha = list.named("Alpha")
        repeat(20) { data.guideWindows(flowOf(GuideWindow(list.channels.keys.toList(), now + it.hours, now + (it + 2).hours)), "en").first() }
        data.programme(alpha, Instant.parse("2026-12-23T19:30:00Z"), "en")
        delay(500)
        assertEquals(before, asked.toList())
    }

    @Test
    fun nothingIsReadNorCountedWhileTheAppIsBehindAnother() = test {
        val alpha = imported().named("Alpha")
        front.value = false
        assertNull(withTimeoutOrNull(500) { rows(alpha) })
        assertNull(withTimeoutOrNull(500) { data.time().first() })
        assertNull(withTimeoutOrNull(500) { data.effectiveList(ListGrouping.COUNTRY).first() })
        front.value = true
        assertTrue(rows(alpha).rows.single().isNotEmpty())
        assertEquals(now, data.time().first())
    }

    private companion object {
        val LIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="alpha.invalid" group-title="Sport",Alpha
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
              <programme start="20261223193000 +0000" stop="20261223203000 +0000" channel="alpha.invalid"><title>Evening News</title><desc>What happened today.</desc></programme>
              <programme start="20261223203000 +0000" stop="20261223223000 +0000" channel="alpha.invalid"><title>Night Film</title></programme>
              <programme start="20261223193000 +0000" stop="20261223223000 +0000" channel="night.invalid"><title>Evening Secret</title></programme>
            </tv>
        """.trimIndent()
    }
}
