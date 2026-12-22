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

    private fun test(body: suspend () -> Unit) = runBlocking {
        try {
            withTimeout(60_000) { body() }
        } catch (e: java.sql.SQLException) {
            throw AssertionError("SQL " + e.stackTrace.filter { (it.className.contains("qorvel") || it.className.contains("qorvel")) && !it.className.contains("WaitingDriver") && !it.className.contains("sqldelight") }.take(5).joinToString("<") { it.className.substringAfterLast(".").take(22) + "." + it.methodName.take(18) + ":" + it.lineNumber }, e)
        }
    }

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

    @Test fun step1() = test { data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())) }

    @Test fun step2() = test {
        val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
        data.importer.await().import(source)
    }

    @Test fun step3() = test { data.guides.await().add(server.url("/g.xml").toString()) }

    @Test fun step4() = test {
        val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
        data.guides.await().link(source, data.guides.await().add(server.url("/g.xml").toString()), GuideOrigin.MANUAL)
    }

    private companion object {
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
