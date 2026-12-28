package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.ChannelUnavailable
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.ktor.utils.io.toByteArray
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.Request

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

    /** The screens read on the one thread of the database, which a stream slow to close would hold for seconds. */
    @Test
    fun aStreamSlowToCloseDoesNotKeepTheScreensFromReading() = test {
        data.groupMode()
        val ticket = data.streamGate.ticket()
        data.streamGate.enter(ticket)
        val waiting = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { data.beforePlaying() }
        delay(300)
        withTimeout(5_000) { data.groupMode() }
        assertFalse(waiting.isCompleted)
        data.streamGate.leave(ticket)
        waiting.await()
    }

    /** A panel may count a connection that waits idle in the pool beside the stream. */
    @Test
    fun theConnectionsOfTheRequestsThatAreOverAreClosedBeforeAStreamOpens() = test {
        listed()
        assertEquals(1, support.okHttp.connectionPool.connectionCount(), "the one of the list is kept for the next request")
        data.streamGate.enter(data.streamGate.ticket())
        assertEquals(0, support.okHttp.connectionPool.connectionCount())
    }

    /** Another app may use the same account by then: the pool would hold the connection for minutes. */
    @Test
    fun theConnectionKeptForTheNextRequestIsClosedAsTheAppGoesBehind() = test {
        val front = MutableStateFlow(true)
        TestAppData(inFront = front).use { own ->
            own.data.net.get(server.url("/a.m3u").toString()) { it.toByteArray() }
            assertEquals(1, own.okHttp.connectionPool.connectionCount())
            front.value = false
            until { own.okHttp.connectionPool.connectionCount() == 0 }
        }
    }

    /** A panel may count beside the stream one that waits for the next request; a server of another name keeps its own. */
    @Test
    fun aRequestToTheServerOfTheStreamLeavesNoConnectionWhileItPlays() = withXtream { channel, _ ->
        val pool = support.okHttp.connectionPool
        val here = xtream.url("/player_api.php")
        suspend fun ask(url: HttpUrl) = data.net.get(url.toString()) { it.toByteArray() }
        data.playbackItem(channel)
        ask(here)
        assertEquals(1, pool.connectionCount(), "nothing plays yet")

        val scope = CoroutineScope(Dispatchers.Default)
        try {
            scope.launch { data.whilePlaying() }
            data.priority.plays.first { it }
            ask(here)
            until { pool.connectionCount() == 0 }
            ask(here.newBuilder().host("127.0.0.1").build())
            delay(200)
            assertEquals(1, pool.connectionCount(), "of another server")
        } finally {
            scope.cancel()
        }
    }

    /** A playlist on one server and its segments on another: both may count the connections, whichever the stream asked last. */
    @Test
    fun aRequestToAnyServerTheStreamCameFromLeavesNoConnectionWhileItPlays() = withXtream { channel, _ ->
        val pool = support.okHttp.connectionPool
        val playlist = xtream.url("/player_api.php")
        val segments = playlist.newBuilder().host("127.0.0.1").build()
        fun stream(url: HttpUrl) = data.streamHttp.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()
            .newCall(Request.Builder().url(url).build()).execute().close()
        data.playbackItem(channel)

        val scope = CoroutineScope(Dispatchers.Default)
        try {
            scope.launch { data.whilePlaying() }
            data.priority.plays.first { it }
            withContext(Dispatchers.IO) {
                stream(playlist)
                stream(segments)
            }
            for (server in listOf(playlist, segments)) {
                data.net.get(server.toString()) { it.toByteArray() }
                delay(500)
                assertEquals(0, pool.connectionCount(), "of ${server.host}")
            }
        } finally {
            scope.cancel()
        }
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

    @Test
    fun aNewPasswordIsTheOneOfTheNextAddress() = withXtream { channel, _ ->
        val before = data.playbackItem(channel).url
        changeAccount(channel.sourceId, isMoved = false)
        assertSwitched(before, data.playbackItem(channel).url, sameServer = true)
    }

    @Test
    fun aNewServerIsTheOneOfTheNextAddress() = withXtream { channel, _ ->
        val before = data.playbackItem(channel).url
        changeAccount(channel.sourceId, isMoved = true)
        assertSwitched(before, data.playbackItem(channel).url, sameServer = false)
    }

    @Test
    fun aNewFormatIsTheOneOfTheNextAddress() = withXtream { channel, _ ->
        val other = if (data.playbackItem(channel).url.endsWith(".ts")) XtreamStreamFormat.HLS else XtreamStreamFormat.TS
        assertEquals(SettingEnd.DONE, data.sourceManager.changeSource(channel.sourceId, SourceChange.Format(other), null).await())
        assertEquals(other == XtreamStreamFormat.TS, data.playbackItem(channel).url.endsWith(".ts"), "the format of the next address")
    }

    @Test
    fun aDeletedSourceGivesNoAddressAnyMore() = withXtream { channel, _ ->
        data.playbackItem(channel)
        assertEquals(SettingEnd.DONE, data.sourceManager.changeSource(channel.sourceId, SourceChange.Delete, null).await())
        assertFailsWith<ChannelUnavailable> { data.playbackItem(channel) }
    }

    /** What plays goes on, on the connection it has, while its source changes under it; the new account is for the next time it is asked for. */
    @Test
    fun theChannelThatPlaysIsNeitherOpenedTwiceNorStartedAgainWhenItsSourceChanges() = withXtream { channel, other ->
        val engine = FakePlaybackEngine<Any>()
        var addresses = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        val session = LiveSession(scope, engine, MutableStateFlow(listOf(channel, other)), channel) { addresses++; data.playbackItem(it) }
        try {
            session.start()
            until { engine.state.value == PlaybackState.Playing }
            val before = engine.item!!.url
            changeAccount(channel.sourceId, isMoved = false)
            delay(1_000)
            assertEquals(1, engine.preparations, "the stream was opened once")
            assertEquals(1, addresses, "its address was asked for once")
            assertTrue(engine.item!!.url == before && engine.state.value == PlaybackState.Playing, "it plays on")

            session.tune(other)
            until { engine.preparations == 2 && engine.state.value == PlaybackState.Playing }
            session.tune(channel)
            until { engine.preparations == 3 && engine.state.value == PlaybackState.Playing }
            assertSwitched(before, engine.item!!.url, sameServer = true)
            assertEquals(3, addresses)
        } finally {
            scope.launch { session.close() }.join()
            scope.cancel()
        }
    }

    private suspend fun until(condition: () -> Boolean) {
        withTimeout(10_000) { while (!condition()) delay(20) }
    }

    /** Never the addresses themselves in what a failure says: they carry the account. */
    private fun assertSwitched(before: String, after: String, sameServer: Boolean) {
        assertTrue(before.contains(FIRST_PASSWORD), "the first address had the first account")
        assertFalse(after.contains(FIRST_PASSWORD), "the next address still has the account of before")
        assertTrue(after.contains(NEXT_PASSWORD), "the next address has the new account")
        assertEquals(sameServer, before.contains(FIRST_PATH) && after.contains(FIRST_PATH), "the server of the next address")
    }

    /** Types another password, on another server when [isMoved], as the form of the source does. */
    private suspend fun changeAccount(sourceId: String, isMoved: Boolean) {
        val flow = data.sourceFlow
        flow.start("")
        until { flow.state.value.let { it is SourceState.Watching || it is SourceState.Editing && it.progress == null } }
        if (isMoved) flow.move(sourceId) else flow.renew(sourceId)
        until { flow.state.value.let { it is SourceState.Editing && it.progress == null && it.form.renewed?.id == sourceId } }
        val form = (flow.state.value as SourceState.Editing).form
        if (isMoved) form[SourceField.SERVER].setTextAndPlaceCursorAtEnd(xtream.url(NEXT_PATH).toString())
        form[SourceField.USERNAME].setTextAndPlaceCursorAtEnd("viewer")
        form[SourceField.PASSWORD].setTextAndPlaceCursorAtEnd(NEXT_PASSWORD)
        flow.submit()
        until { flow.state.value is SourceState.Watching }
    }

    private val xtream = MockWebServer()

    /** A source of an Xtream provider with two channels, which it gives whatever the account. */
    private fun withXtream(body: suspend (Channel, Channel) -> Unit) = test {
        xtream.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse(
                body = when (request.url.queryParameter("action")) {
                    null -> """{"user_info":{"auth":1,"status":"Active","allowed_output_formats":["ts","m3u8"]},"server_info":{}}"""
                    "get_live_categories" -> """[{"category_id":"1","category_name":"Sport"}]"""
                    "get_live_streams" -> """[{"stream_id":7,"name":"Gamma","category_id":"1"},{"stream_id":8,"name":"Omega","category_id":"1"}]"""
                    else -> "[]"
                },
            )
        }
        xtream.start()
        try {
            val entry = SourceEntry.Xtream(xtream.url(FIRST_PATH).toString(), "viewer", FIRST_PASSWORD).resolve()
            val id = data.sources.await().add("Panel", entry.addresses.single(), entry.secrets)
            data.importer.await().import(id)
            val channels = data.liveGroups().first { !it.isNullOrEmpty() }!!.flatMap { it.channels }.map { it.channel }
            body(channels[0], channels[1])
        } finally {
            xtream.close()
        }
    }

    private companion object {
        const val FIRST_PATH = "/panel"
        const val NEXT_PATH = "/moved"
        const val FIRST_PASSWORD = "fictive-first"
        const val NEXT_PASSWORD = "fictive-next"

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
