package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.player.AsideForRefresh
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.sources.SOURCES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** A source refreshed from the settings while a channel of it plays in their window, its panel counting the connections. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class RefreshBesideStreamTest : ProfilesAppTest() {
    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)

    /** The streams and the lists, in the order they are asked for; what the panel sees open as each list is. */
    private val asked = CopyOnWriteArrayList<String>()
    private val openAtList = CopyOnWriteArrayList<Int>()
    private val release = CountDownLatch(1)

    @After
    fun letGo() {
        release.countDown()
        connections?.close()
    }

    /** The panel answers its list with [answer] once [release] is down. */
    private fun refreshWhileItPlays(answer: () -> MockResponse = { MockResponse(body = LIST) }) {
        graph = app.start()
        connections = WatchedConnections(app.server.port)
        app.serveXtream()
        app.answer("/panel/player_api.php#get_live_streams", LIST)
        app.answer("/panel/live/$USER/$PASSWORD/7.ts") { asked += STREAM; app.heldStream() }
        runBlocking {
            val entry = SourceEntry.Xtream(relay.url("/panel"), USER, PASSWORD).resolve()
            source = graph.sources.await().add("Fictive", entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
        }
        show()
        awaitCursor("Gamma")
        press(Remote.OK)
        awaitAsked(STREAM)
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
        awaitFocus("Fictive")
        press(Remote.RIGHT)
        app.answer("/panel/player_api.php#get_live_streams") {
            openAtList += openNowOnceSeen()
            asked += "list"
            release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            answer()
        }
        downTo("Mettre à jour maintenant")
        press(Remote.OK)
        awaitAsked(STREAM, "list")
        assertEquals("the download alone", listOf(1), openAtList)
        await(MESSAGE)
    }

    /** A closed connection takes a moment to be seen closed. */
    private fun openNowOnceSeen(): Int {
        val until = System.nanoTime() + SEEN_CLOSED_NS
        while (relay.openNow() > 1 && System.nanoTime() < until) Thread.sleep(5)
        return relay.openNow()
    }

    private fun awaitAsked(vararg what: String) {
        compose.waitUntil(TIMEOUT_MS) { asked.size >= what.size }
        assertEquals(what.toList(), asked)
    }

    private fun refreshing() = runBlocking { graph.sourceManager.refreshing.first() }

    private fun awaitRefreshed() = compose.waitUntil(TIMEOUT_MS) { refreshing().isEmpty() }

    @Test
    fun theChannelIsClosedForTheDownloadThenPlaysAgain() {
        refreshWhileItPlays()
        // Not for a moment only.
        compose.mainClock.advanceTimeBy(AsideForRefresh.STOPPED_WAITS.inWholeMilliseconds)
        await(MESSAGE)
        release.countDown()
        awaitRefreshed()
        awaitAsked(STREAM, "list", STREAM)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(MESSAGE)).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun theChannelPlaysAgainWhenThePanelRefusesItsList() {
        refreshWhileItPlays { MockResponse(code = 403) }
        release.countDown()
        awaitRefreshed()
        awaitAsked(STREAM, "list", STREAM)
    }

    @Test
    fun theChannelPlaysAgainWhileTheListIsStillBeingWritten() {
        val written = CountDownLatch(1)
        refreshWhileItPlays()
        app.beforeQuery = { sql -> if (READ_BEFORE_IN_PLACE in sql) written.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        try {
            release.countDown()
            awaitAsked(STREAM, "list", STREAM)
            assertEquals(setOf(source), refreshing())
        } finally {
            app.beforeQuery = {}
            written.countDown()
        }
        awaitRefreshed()
        assertEquals("closed no more", 2, asked.count { it == STREAM })
    }

    /** The panel never gives its list: the refresh is given up for the channel chosen, once its connection is closed. */
    @Test
    fun aChannelChosenWhileThePanelIsSlowPlaysInsteadOfTheRefresh() {
        refreshWhileItPlays()
        val openAtStream = CopyOnWriteArrayList<Int>()
        app.answer("/panel/live/$USER/$PASSWORD/8.ts") {
            openAtStream += openNowOnceSeen()
            asked += OTHER
            app.heldStream()
        }
        repeat(5) { if (compose.onAllNodes(hasTestTag(SETTINGS_TAG) or hasTestTag(SOURCES_TAG)).fetchSemanticsNodes().isNotEmpty()) back() }
        fromTheGroupsToAChannel()
        press(Remote.DOWN)
        awaitCursor("Zeta")
        press(Remote.OK)
        await(MESSAGE)
        press(Remote.UP)
        awaitCursor("Gamma")
        press(Remote.DOWN)
        awaitCursor("Zeta")

        awaitAsked(STREAM, "list", OTHER)
        assertEquals("the stream alone", listOf(1), openAtStream)
        await(GIVEN_UP)
        awaitCursor("Zeta")
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(GIVEN_UP)).fetchSemanticsNodes().isEmpty() }
        awaitRefreshed()
    }

    /** Behind, the download stops and nothing plays; in front again, the channel does. */
    @Test
    fun theAppLeftMeanwhilePlaysTheChannelAsItComesBack() {
        refreshWhileItPlays()
        leaveAndComeBack {
            awaitRefreshed()
            assertEquals(listOf(STREAM, "list"), asked)
        }
        compose.waitUntil(TIMEOUT_MS) { asked.count { it == STREAM } == 2 }
    }

    private companion object {
        const val STREAM = "stream"
        const val GIVEN_UP = "Actualisation interrompue"
        const val OTHER = "other stream"
        const val MESSAGE = "Mise à jour, puis lecture…"
        const val LIST = """[{"stream_id":7,"name":"Gamma","category_id":"1"},{"stream_id":8,"name":"Zeta","category_id":"1"}]"""

        /** What an import reads once its list is downloaded, before it is put in place. */
        const val READ_BEFORE_IN_PLACE = "SELECT epg_match.epg_source_id, epg_match.xmltv_id, channel.has_catchup"
        const val SEEN_CLOSED_NS = 1_000_000_000L
    }
}
