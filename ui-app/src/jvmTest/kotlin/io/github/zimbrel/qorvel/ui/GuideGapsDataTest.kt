package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** The channels to match: found over a real list and a real guide, offered the guide's channels, and given one for the household. */
class GuideGapsDataTest {
    private val server = MockWebServer()
    private val support = TestAppData()
    private val data get() = support.data

    @BeforeTest
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse.Builder().body(if (request.url.encodedPath.endsWith(".xml")) GUIDE else LIST).build()
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun listAndGuide(): Pair<String, String> {
        val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
        data.importer.await().import(source)
        val guide = data.guides.await().add(server.url("/g.xml").toString())
        data.guides.await().link(source, guide, GuideOrigin.MANUAL)
        data.guideImporter.await().import(guide)
        return source to guide
    }

    @Test
    fun channelsWithoutAGuideAreFoundAndOfferedTheChannelsOfTheGuide() = test {
        val (source, _) = listAndGuide()
        val gaps = data.guideGaps().first()
        assertEquals(setOf("Zulu Channel", "Yankee Channel").size, gaps.unmatched.size)
        assertEquals(setOf("Zulu Channel", "Yankee Channel"), data.channelNames(source).values.map { it.first }.toSet())
        assertEquals(listOf("Quebec Network"), data.guideOffers(source).flatMap { it.names })
    }

    @Test
    fun aGuideChosenIsKeptForTheChannelAndTakenBack() = test {
        val (source, guide) = listAndGuide()
        val channel: Channel = data.guideGaps().first().unmatched.first()
        assertEquals(source, channel.sourceId)
        assertEquals(SettingEnd.DONE, data.chooseGuide(channel, GuideChannel(guide, "quebec.invalid"), null).await())
        val chosen = data.guideGaps().first { channel in it.chosen }
        assertEquals(listOf("Quebec Network"), chosen.chosen[channel])
        assertEquals(SettingEnd.DONE, data.chooseGuide(channel, null, null).await())
        assertTrue(channel !in data.guideGaps().first { channel !in it.chosen }.chosen)
    }

    /** Neither the adult channel nor the hidden one is even named; the third, whose other quality is for adults, is. */
    @Test
    fun whatTheListDoesNotShowIsNotNamed() = test {
        val own = MockWebServer().apply { dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(if (request.url.encodedPath.endsWith(".xml")) GUIDE else SECRETS).build() }; start() }
        try {
            val source = data.sources.await().add("Secrets", null, SourceSecrets.M3u(own.url("/s.m3u").toString()))
            data.importer.await().import(source)
            val guide = data.guides.await().add(own.url("/g.xml").toString())
            data.guides.await().link(source, guide, GuideOrigin.MANUAL)
            data.guideImporter.await().import(guide)
            val keys = data.channels.await().names(source).associate { it.name to it.key }
            assertEquals(5, keys.size)
            fun channel(name: String) = Channel(source, keys.getValue(name))
            withTimeoutOrNull(10_000) { data.liveGroups().first { groups -> groups != null && groups.flatMap { it.channels }.map { it.name }.toSet() == setOf("Alpha", "Mike", "Night") } }
                ?: error("listed: ${data.liveGroups().first()!!.map { group -> group.name to group.channels.map { it.name } }}")
            data.overlayEditor.await().profile(data.profileId()).hide(data.effectiveLists.await().delivered(listOf(channel("Mike"))).values.toList())

            data.liveGroups().first { groups -> groups != null && groups.flatMap { it.channels }.map { it.name }.toSet() == setOf("Alpha", "Night") }

            val gaps = data.guideGaps().first()
            assertEquals(setOf(channel("Alpha"), channel("Night")), gaps.unmatched.toSet())
            assertEquals(emptyMap(), gaps.chosen)
            assertEquals(setOf("Alpha", "Night"), data.channelNames(source).values.map { it.first }.toSet())

            // Given a guide by hand, from the TV for one, the adult channel is not named either.
            assertEquals(SettingEnd.DONE, data.chooseGuide(channel("Zulu XXX"), GuideChannel(guide, "quebec.invalid"), null).await())
            assertEquals(SettingEnd.DONE, data.chooseGuide(channel("Alpha"), GuideChannel(guide, "quebec.invalid"), null).await())
            assertEquals(setOf(channel("Alpha")), data.guideGaps().first { it.chosen.isNotEmpty() }.chosen.keys)
            assertTrue(data.guideMatches.await().gaps(showsAdults = false).first().chosen.containsKey(channel("Zulu XXX")), "it has its guide all the same")
        } finally {
            own.close()
        }
    }

    /** Of a provider that gives neither a name nor a number to some: the same as in the list of the channels, never an empty line. */
    @Test
    fun aChannelWithoutANameIsCalledByTheNumberTheListShows() = test {
        val own = MockWebServer().apply { enqueue(MockResponse.Builder().body(NAMELESS).build()); start() }
        try {
            val source = data.sources.await().add("Nameless", null, SourceSecrets.M3u(own.url("/n.m3u").toString()))
            data.importer.await().import(source)
            val listed = data.liveGroups().first { !it.isNullOrEmpty() }!!.flatMap { it.channels }.associate { it.channel.key to it.name }

            val named = data.channelNames(source)

            assertEquals(listOf("Zulu Channel", "2", "40", "4"), named.values.map { it.first })
            assertEquals(listed.filterValues { it.all(Char::isDigit) }, named.mapValues { it.value.first }.filterValues { it.all(Char::isDigit) })
            assertTrue(named.values.all { (name, number) -> name.toIntOrNull() == null || number == null }, "its number is not said twice")
        } finally {
            own.close()
        }
    }

    private companion object {
        val SECRETS = """
            #EXTM3U
            #EXTINF:-1 group-title="Sport",Alpha
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/2
            #EXTINF:-1 group-title="Adult XXX",Zulu XXX
            http://s.invalid/3
            #EXTINF:-1 group-title="Sport",Night
            http://s.invalid/4
            #EXTINF:-1 group-title="Adult XXX",Night HD
            http://s.invalid/5
        """.trimIndent() + "\n"
        val NAMELESS = """
            #EXTM3U
            #EXTINF:-1 group-title="Sport",Zulu Channel
            http://s.invalid/1
            #EXTINF:-1 group-title="Sport",
            http://s.invalid/2
            #EXTINF:-1 tvg-chno="40" group-title="Sport",
            http://s.invalid/3
            #EXTINF:-1,
            http://s.invalid/4
        """.trimIndent() + "\n"
        val LIST = """
            #EXTM3U
            #EXTINF:-1 group-title="Sport",Zulu Channel
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Yankee Channel
            http://s.invalid/2
        """.trimIndent() + "\n"
        val GUIDE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="quebec.invalid"><display-name>Quebec Network</display-name></channel>
              <programme start="20261222180000 +0000" stop="20261222190000 +0000" channel="quebec.invalid"><title>Show</title></programme>
            </tv>
        """.trimIndent()
    }
}
