package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.GuideDay
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.ui.guide.dayStart
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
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

/** What the provider itself says is on, for a channel no guide covers yet. Fictive values only. */
class ShortGuideAppDataTest {
    private val support = TestAppData()
    private val data get() = support.data
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val now = Clock.System.now()

    @BeforeTest
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val action = request.url.queryParameter("action").orEmpty()
                asked += action
                return MockResponse.Builder().body(
                    when (action) {
                        "" -> """{"user_info":{"auth":1,"status":"Active"}}"""
                        "get_live_categories" -> """[{"category_id":"1","category_name":"News"}]"""
                        "get_live_streams" -> """[{"stream_id":7,"name":"Gamma","category_id":"1"}]"""
                        "get_short_epg" -> """{"epg_listings":[{"title":"The news","start_timestamp":"${(now - 10.minutes).epochSeconds}","stop_timestamp":"${(now + 50.minutes).epochSeconds}"}]}"""
                        else -> "[]"
                    },
                ).build()
            }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun listed(): LiveChannel {
        val entry = SourceEntry.Xtream(server.url("/panel").toString(), "user", "pass").resolve()
        val id = data.sources.await().add("Panel", entry.addresses.single(), entry.secrets)
        data.importer.await().import(id)
        return data.liveGroups().first { !it.isNullOrEmpty() }!!.single().channels.single()
    }

    @Test
    fun aChannelWithoutAGuideShowsWhatItsProviderSaysIsOn() = test {
        val channel = listed().channel
        val shown = launch { data.whileProgrammesShown() }
        assertEquals("The news", data.onAir(channel, "en").first { it.current != null }.current?.title)
        assertEquals(listOf<String?>("The news"), data.programmes(channel, "en").first { it.isNotEmpty() }.map { it.title })
        assertEquals(1, asked.count { it == "get_short_epg" }, "asked once for both")
        shown.cancel()
    }

    /** As the line of the channel does, and for today alone. */
    @Test
    fun todayIsCompletedByWhatItsProviderSaysAndNoOtherDay() = test {
        val channel = listed().channel
        val shown = launch { data.whileProgrammesShown() }
        fun day(from: Int) = data.programmesOn(channel, flowOf(GuideDay(dayStart(now, from), dayStart(now, from + 1))), "en")
        for (away in listOf(-1, 1)) assertEquals(emptyList(), withTimeoutOrNull(3_000) { day(away).first { it.programmes.isNotEmpty() } }?.programmes.orEmpty())
        assertEquals(0, asked.count { it == "get_short_epg" })
        assertEquals("The news", data.onAir(channel, "en").first { it.current != null }.current?.title)
        assertEquals(listOf<String?>("The news"), day(0).first { it.programmes.isNotEmpty() }.programmes.map { it.title })
        assertEquals(1, asked.count { it == "get_short_epg" }, "asked once for both")
        shown.cancel()
    }

    @Test
    fun theProviderIsNotAskedWhileNoScreenShowsTheProgrammes() = test {
        val channel = listed().channel
        val following = launch { data.onAir(channel, "en").collect {} }
        delay(2_000)
        assertEquals(0, asked.count { it == "get_short_epg" })
        following.cancel()
    }
}
