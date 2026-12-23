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

    /**
     * Waits for all that a channel asks for, then checks that each was asked once: [session], the address and the stream in that order,
     * and what is on at any time once the session is open, for nothing holds it back until the stream.
     */
    private fun awaitZap(vararg session: String) {
        val inOrder = session.toList() + listOf("create_link", PLAY)
        compose.waitUntil(TIMEOUT_MS) { asked.containsAll(inOrder + SHORT_GUIDE) }
        val all = asked.toList()
        assertEquals("the address, then the stream, once each: $all", inOrder, all - SHORT_GUIDE)
        assertEquals("the session first: $all", session.toList(), all.take(session.size))
    }

    /** The session is opened by the first channel; a zap then asks for the address, the stream, and what is on. */
    @Test
    fun aZapAsksForOneAddressAndOneStream() {
        graph = app.start()
        connections = WatchedConnections(app.server.port)
        app.servePortal()
        serve("handshake") { MockResponse(body = """{"js":{"token":"FICTIVE"}}""") }
        serve("get_profile") { MockResponse(body = """{"js":{"id":"1"}}""") }
        serve("create_link") { MockResponse(body = """{"js":{"cmd":"ffmpeg ${relay.url("/$PLAY")}"}}""") }
        serve(SHORT_GUIDE) { MockResponse(body = """{"js":[]}""") }
        serve(PLAY) { app.heldStream() }
        runBlocking {
            val entry = SourceEntry.Stalker(relay.url("/portal.php"), MAC, "").resolve()
            graph.importer.await().import(graph.sources.await().add("Portal", entry.addresses.single(), entry.secrets))
        }
        show()
        awaitCursor("Delta")
        asked.clear()
        press(Remote.OK)
        awaitZap("handshake", "get_profile")
        asked.clear()
        val opened = relay.openedSoFar()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        press(Remote.OK)
        awaitZap()
        assertEquals("one connection for each", opened + 3, relay.openedSoFar())
    }

    private companion object {
        const val PLAY = "play"
        const val SHORT_GUIDE = "get_short_epg"
    }
}
