package io.github.zimbrel.qorvel.tv

import android.view.KeyEvent
import android.view.Window
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.live.IDLE_WARNING_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_PLACEHOLDER_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.reminders.REMINDER_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/**
 * Playback stopped once nobody touched the remote for the delay chosen, over the whole app: its stream comes through a relay that
 * sees its connection as a provider would. The time nobody touched the remote is the test's own; the screens' clock moves by seconds.
 * Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class IdleStopAppTest : ProfilesAppTest() {

    private var now = 10.hours
    private var connections: WatchedConnections? = null

    @After
    fun closeRelay() {
        connections?.close()
    }

    /** Delta and Epsilon, their streams held open through the relay; playback stops after an hour. */
    private fun start(): WatchedConnections {
        app.elapsed = { now }
        graph = app.start()
        val relay = WatchedConnections(app.server.port).also { connections = it }
        app.answer("/play") { app.heldStream() }
        showPortal()
        app.answer("/portal.php#create_link", """{"js":{"cmd":"ffmpeg ${relay.url("/play")}"}}""")
        runBlocking { assertEquals(SettingEnd.DONE, graph.chooseIdleStop(1).await()) }
        return relay
    }

    private fun playFullScreen(relay: WatchedConnections) {
        watchFullScreen { press(Remote.OK) }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PLAYER_TAG)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
    }

    /** Nobody touches the remote for [time]; the screens take a little more than a second to see it. */
    private fun idle(time: Duration) {
        now += time
        compose.mainClock.advanceTimeBy(1_100)
        compose.waitForIdle()
    }

    private fun warns() = compose.onAllNodes(hasTestTag(IDLE_WARNING_TAG)).fetchSemanticsNodes().isNotEmpty()

    /** A key no screen does anything with, as the window [window] receives it from the system. */
    private fun keyWithoutAction(window: Window) = compose.runOnIdle {
        listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { window.callback.dispatchKeyEvent(KeyEvent(it, KeyEvent.KEYCODE_F12)) }
    }

    @Test
    fun withoutAnAnswerPlaybackStopsItsConnectionIsClosedAndTheListShowsOnTheChannel() {
        val relay = start()
        playFullScreen(relay)
        idle(1.hours)
        assertTrue(warns())
        idle(1.minutes)
        awaitCursor("Delta")
        compose.onNode(hasTestTag(PLAYER_TAG)).assertDoesNotExist()
        assertTrue(!warns())
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        val opened = relay.openedSoFar()
        app.routes()

        // Nothing plays again by itself: the refreshes held back meanwhile may go, not the stream.
        repeat(5) { idle(1.minutes) }
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals(emptyList<String>(), app.routes().filter { it == "/play" || it.endsWith("#create_link") })
        assertEquals(opened, relay.openedSoFar())
        assertEquals(0, relay.openNow())
    }

    /** In the window of the list, the list stays where the remote left it: only the window goes empty. */
    @Test
    fun inTheWindowOfTheListOnlyTheWindowGoesEmpty() {
        val relay = start()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(INSET_TAG)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        compose.onNode(hasTestTag(INSET_PLACEHOLDER_TAG)).assertDoesNotExist()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        idle(1.hours)
        assertTrue(warns())
        idle(1.minutes)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        assertTrue(!warns())
        awaitCursor("Epsilon")
        compose.onNode(hasTestTag(INSET_PLACEHOLDER_TAG)).assertExists()
        val opened = relay.openedSoFar()
        app.routes()

        repeat(5) { idle(1.minutes) }
        Thread.sleep(500)
        compose.waitForIdle()
        assertEquals(emptyList<String>(), app.routes().filter { it == "/play" || it.endsWith("#create_link") })
        assertEquals(opened, relay.openedSoFar())
        awaitCursor("Epsilon")
    }

    /** Over the settings, they stay open and Back gives the list back where it was left for them. */
    @Test
    fun inTheWindowOfTheSettingsTheyStayAsTheyAre() {
        val relay = start()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        openSettings()
        compose.onNode(hasTestTag(INSET_TAG)).assertExists()
        idle(1.hours)
        assertTrue(warns())
        idle(1.minutes)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 0 }
        awaitFocus("Lecture")
        back()
        awaitCursor("Réglages")
    }

    @Test
    fun aKeyWithoutActionStartsTheCountAgainAndOneOnTheWarningClosesIt() {
        val relay = start()
        playFullScreen(relay)
        idle(50.minutes)
        keyWithoutAction(window())
        idle(50.minutes)
        assertTrue(!warns())
        idle(10.minutes)
        assertTrue(warns())
        compose.onNode(isFocused() and hasTestTag(IDLE_WARNING_TAG)).performKeyInput { pressKey(Key.Back) }
        compose.waitForIdle()
        assertTrue(!warns())
        compose.onNode(hasTestTag(PLAYER_TAG)).assertExists()
        assertEquals(1, relay.openNow())
    }

    /** A reminder that comes is no key; one pressed on it is, as on any window of the app. */
    @Test
    fun aReminderToldDoesNotStartTheCountAgainAKeyOnItDoes() {
        val relay = start()
        playFullScreen(relay)
        val before = graph.touches.presses.value
        runBlocking {
            val lists = graph.channelLists().filterNotNull().first()
            val epsilon = lists.channels.entries.single { it.value.name == "Epsilon" }.key
            val time = Clock.System.now()
            assertEquals(ReminderEnd.DONE, graph.reminders(inUse()).set(epsilon, ListedProgramme(time - 10.minutes, time + 50.minutes, "Magazine")).await())
        }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(REMINDER_TAG)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(before, graph.touches.presses.value)
        // While it is told, nothing is counted: no warning over it.
        idle(1.hours)
        assertTrue(!warns())
        keyWithoutAction(ShadowDialog.getLatestDialog().window!!)
        assertEquals(before + 1, graph.touches.presses.value)
    }

    /** The question to quit is a window of the app as any other. */
    @Test
    fun aKeyOnADialogCounts() {
        start()
        repeat(2) { back() }
        await("Quitter QorveL ?")
        val before = graph.touches.presses.value
        keyWithoutAction(ShadowDialog.getLatestDialog().window!!)
        assertEquals(before + 1, graph.touches.presses.value)
    }
}
