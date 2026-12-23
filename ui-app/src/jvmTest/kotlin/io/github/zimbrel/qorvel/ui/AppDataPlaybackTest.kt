package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** What plays on the data of the apps: the list of channels, their addresses, the gate of the streams and the priority over the refreshes. Fictive values only. */
class AppDataPlaybackTest {
    private val support = TestAppData()
    private val data get() = support.data
    private val server = MockWebServer()

    @BeforeTest
    fun start() {
        server.enqueue(MockResponse.Builder().body(LIST).build())
        server.start()
    }

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun listed(): String {
        val id = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
        data.importer.await().import(id)
        return id
    }

    @Test
    fun theGroupsComeWithTheNamesOfTheirChannels() = test {
        listed()
        val groups = data.liveGroups().first { !it.isNullOrEmpty() }!!
        assertEquals(setOf("Alpha", "Mike"), groups.flatMap { g -> g.channels.map { it.name } }.toSet())
    }

    @Test
    fun theAdultChannelsAreNeitherListedNorOpenableAndTheScreenKnowsIt() = test {
        val own = MockWebServer()
        own.enqueue(MockResponse.Builder().body(WITH_ADULTS).build())
        own.start()
        try {
            val id = data.sources.await().add("Adults", null, SourceSecrets.M3u(own.url("/b.m3u").toString()))
            data.importer.await().import(id)
        } finally {
            own.close()
        }
        val groups = data.liveGroups().first { !it.isNullOrEmpty() }!!
        val names = groups.flatMap { g -> g.channels.map { it.name } }
        assertEquals(setOf("Alpha"), names.toSet(), "no adult group, no adult channel of a plain group")
        assertFalse(groups.any { it.name?.contains("XXX") == true })
        assertTrue(data.hidesAdults().first { true })
    }

    @Test
    fun aListWithoutAdultChannelsSaysNothing() = test {
        listed()
        data.liveGroups().first { !it.isNullOrEmpty() }
        assertFalse(data.hidesAdults().first())
    }

    @Test
    fun aChannelsAddressIsComposedAtTheTimeItIsAskedFor() = test {
        listed()
        val channel = data.liveGroups().first { !it.isNullOrEmpty() }!!.flatMap { it.channels }.first { it.name == "Alpha" }.channel
        assertEquals("http://s.invalid/1", data.playbackItem(channel).url)
        assertEquals("http://s.invalid/1", data.playbackItem(channel).url)
    }

    @Test
    fun aStreamOpenHoldsBackTheNextAddress() = test {
        val ticket = data.streamGate.ticket()
        data.streamGate.enter(ticket)
        val waiting = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { data.beforePlaying(); true }
        delay(300)
        assertFalse(waiting.isCompleted, "no address is asked beside a stream that is still open")
        data.streamGate.leave(ticket)
        assertTrue(withTimeout(10_000) { waiting.await() })
    }

    @Test
    fun aRefreshGivesWayToWhatPlays() = test {
        val playing = launch { data.whilePlaying() }
        delay(200)
        var ran = false
        val completed = data.priority.unlessPlaying { ran = true }
        assertFalse(completed, "a refresh asked while something plays does not start")
        assertFalse(ran)
        playing.cancel()
        playing.join()
        assertTrue(data.priority.unlessPlaying { ran = true })
        assertTrue(ran)
    }

    @Test
    fun aChannelWithoutAGuideShowsNothingAndHasNoProgrammes() = test {
        listed()
        val channel = data.liveGroups().first { !it.isNullOrEmpty() }!!.flatMap { it.channels }.first().channel
        assertEquals(io.github.zimbrel.qorvel.core.db.OnAir.NOTHING, data.onAir(channel, "en").first())
        assertTrue(data.programmes(channel, "en").first().isEmpty())
        assertEquals(null, data.replayItem(channel, io.github.zimbrel.qorvel.core.catchup.ReplaySlot(kotlin.time.Instant.fromEpochMilliseconds(0), kotlin.time.Instant.fromEpochMilliseconds(1000)), kotlin.time.Duration.ZERO))
    }

    private companion object {
        val WITH_ADULTS = """
            #EXTM3U
            #EXTINF:-1 group-title="Sport",Alpha
            http://s.invalid/1
            #EXTINF:-1 group-title="XXX Night",Night
            http://s.invalid/3
            #EXTINF:-1 group-title="Sport",Night XXX HD
            http://s.invalid/4
        """.trimIndent() + "\n"

        val LIST = """
            #EXTM3U
            #EXTINF:-1 group-title="Sport",Alpha
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/2
        """.trimIndent() + "\n"
    }
}
