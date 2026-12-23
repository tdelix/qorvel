package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** What a zap asks of a portal whose streams come from the same server, as it sees it. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class PortalZapTest : ProfilesAppTest() {
    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)
    private val asked = CopyOnWriteArrayList<String>()

    @After
    fun closeRelay() {
        connections?.close()
    }

    private fun serve(action: String, answer: () -> MockResponse) = app.answer(if (action == PLAY) "/$PLAY" else "/portal.php#$action") {
        asked += action
        answer()
    }

    private fun awaitAsked(action: String) = compose.waitUntil(TIMEOUT_MS) { action in asked }

    /** The session is opened by the first channel; a zap then asks for the address, the stream, and what is on. */
    @Test
    fun aZapAsksForOneAddressAndOneStream() {
        graph = app.start()
        connections = WatchedConnections(app.server.port)
        app.servePortal()
        serve("handshake") { MockResponse(body = """{"js":{"token":"FICTIVE"}}""") }
        serve("get_profile") { MockResponse(body = """{"js":{"id":"1"}}""") }
        serve("create_link") { MockResponse(body = """{"js":{"cmd":"ffmpeg ${relay.url("/$PLAY")}"}}""") }
        serve("get_short_epg") { MockResponse(body = """{"js":[]}""") }
        serve(PLAY) { app.heldStream() }
        runBlocking {
            val entry = SourceEntry.Stalker(relay.url("/portal.php"), MAC, "").resolve()
            graph.importer.await().import(graph.sources.await().add("Portal", entry.addresses.single(), entry.secrets))
        }
        show()
        awaitCursor("Delta")
        asked.clear()
        press(Remote.OK)
        awaitAsked("get_short_epg")
        assertEquals(listOf("handshake", "get_profile", "create_link", PLAY, "get_short_epg"), asked)
        asked.clear()
        val opened = relay.openedSoFar()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        press(Remote.OK)
        awaitAsked("get_short_epg")
        assertEquals(listOf("create_link", PLAY, "get_short_epg"), asked)
        assertEquals("one connection for each", opened + 3, relay.openedSoFar())
    }

    private companion object {
        const val PLAY = "play"
    }
}
