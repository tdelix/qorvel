package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentDialog
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.tv.remote.GestureTiming
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.CLOSING
import io.github.zimbrel.qorvel.tv.guide.GUIDE_GROUPS_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.player.media3.WatchedConnections
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.rail.SOON_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/** The rail above each screen, over the whole app and with the remote: where each press leads, and that what plays plays on. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class RailJourneysTest : ProfilesAppTest() {

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT_MS) { has(tag) }

    private fun awaitOnTheRail(entry: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(entry) and hasAnyAncestor(hasTestTag(RAIL_TAG)), TIMEOUT_MS)

    private fun tap(key: Key, millis: Long = 50) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    /** Not taken for the first of two. */
    private fun singleBack() {
        back()
        compose.mainClock.advanceTimeBy(GestureTiming.DEFAULT_DOUBLE_TAP_MILLIS + 100)
        compose.waitForIdle()
    }

    /** From the whole screen, whose banner may show: it goes first. */
    private fun fromTheLiveToTheGroups() {
        repeat(2) { if (!has(CHANNEL_LIST_TAG)) singleBack() }
        awaitTag(CHANNEL_LIST_TAG)
    }

    /** Sees the connections of the streams, as a provider would. */
    private lateinit var relay: WatchedConnections

    @After
    fun closeRelay() = relay.close()

    /** Delta and Epsilon, their streams held open through the relay. */
    private fun start() {
        graph = app.start()
        relay = WatchedConnections(app.server.port)
        app.answer("/play") { app.heldStream() }
        showPortal()
        app.answer("/portal.php#create_link", """{"js":{"cmd":"ffmpeg ${relay.url("/play")}"}}""")
    }

    /** The only one that was ever opened is still there. */
    private fun assertOneStream() = assertEquals("opened so far, open now", 1 to 1, relay.openedSoFar() to relay.openNow())

    /** Delta on the whole screen, its banner hidden. */
    private fun watch() {
        watchFullScreen { press(Remote.OK) }
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { relay.openNow() == 1 }
        singleBack()
        assertFalse(has(CHANNEL_LIST_TAG))
    }

    /** Right gives each screen back as it was, the remote where it was in it. */
    @Test
    fun theRailIsAboveEachScreenOnItsEntryAndRightGivesItBack() {
        start()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        press(Remote.LEFT, Remote.LEFT)
        awaitOnTheRail("TV")
        assertFalse("nothing of the list is read under it", has(CHANNEL_LIST_TAG))
        press(Remote.RIGHT)
        compose.onNode(hasTestTag(CHANNEL_LIST_TAG)).assertIsFocused()
        press(Remote.RIGHT)
        awaitCursor("Epsilon")

        tap(Key.Guide)
        awaitTag(GUIDE_TAG)
        repeat(2) { back() }
        awaitOnTheRail("TV")
        press(Remote.RIGHT)
        compose.onNode(hasTestTag(GUIDE_TAG)).assertIsFocused()
        assertTrue("still in its groups", has(GUIDE_GROUPS_TAG))

        press(Remote.LEFT)
        awaitOnTheRail("TV")
        press(Remote.UP, Remote.OK)
        awaitFocus("Lecture")
        press(Remote.DOWN)
        awaitFocus("Guide et liste")
        press(Remote.LEFT)
        awaitOnTheRail("Réglages")
        press(Remote.RIGHT)
        awaitFocus("Guide et liste")
        back()
        awaitOnTheRail("Réglages")
        press(Remote.UP, Remote.UP, Remote.OK)
        compose.onNode(hasTestTag(SEARCH_TEXT_TAG)).assertIsFocused()
        compose.onNode(hasTestTag(SEARCH_TEXT_TAG)).performTextReplacement("Eps")
        back()
        awaitOnTheRail("Rechercher")
        press(Remote.OK)
        // The same as Right on the entry of the screen under the rail.
        compose.onNode(hasTestTag(SEARCH_TEXT_TAG)).assertIsFocused()
        compose.onNode(hasTestTag(SEARCH_TEXT_TAG) and hasText("Eps")).assertExists()
        assertEquals("nothing was watched", 0, relay.openedSoFar())
    }

    /** From the whole screen, the banner hidden: Back, Back or Left, Up, OK. */
    @Test
    fun theSettingsAreFourPressesFromTheLive() {
        start()
        watch()
        listOf(::back, { press(Remote.LEFT) }).forEach { secondPress ->
            fromTheLiveToTheGroups()
            secondPress()
            awaitOnTheRail("TV")
            press(Remote.UP, Remote.OK)
            awaitFocus("Lecture")
            holdBack()
            compose.waitUntil(TIMEOUT_MS) { !has(SETTINGS_TAG) }
            compose.mainClock.advanceTimeBy(1_000)
        }
        assertOneStream()
    }

    /** Back three times, never held: the groups, the rail, the question; then Right and OK. */
    @Test
    fun leavingTheAppIsFivePressesFromTheLive() {
        start()
        watch()
        singleBack()
        awaitTag(CHANNEL_LIST_TAG)
        singleBack()
        awaitOnTheRail("TV")
        singleBack()
        awaitTag(QUIT_DIALOG_TAG)
        awaitFocus("Annuler")
        press(Remote.RIGHT)
        awaitFocus("Quitter")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isFinishing() }
    }

    /** The key given to closing the list goes past the rail: to what plays on the whole screen, or to the question of leaving. */
    @Test
    fun theKeyThatClosesTheListGoesPastTheRail() {
        start()
        assertEquals(SettingEnd.DONE, runBlocking { graph.changeRemote({ CLOSING }).await() })
        compose.waitForIdle()
        tap(Key.ProgramRed)
        awaitTag(QUIT_DIALOG_TAG)
        assertFalse(has(RAIL_TAG))
        awaitFocus("Annuler")
        press(Remote.OK)
        awaitNoDialog()

        watch()
        singleBack()
        awaitTag(CHANNEL_LIST_TAG)
        tap(Key.ProgramRed)
        compose.waitUntil(TIMEOUT_MS) { !has(CHANNEL_LIST_TAG) }
        assertFalse(has(RAIL_TAG))
        compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
        assertOneStream()
    }

    /** The channel in the window: the rail, each of its screens and back, without a stream closed, opened again or doubled. */
    @Test
    fun whatPlaysPlaysOnThroughEachEntry() {
        start()
        watch()
        singleBack()
        press(Remote.LEFT)
        awaitOnTheRail("TV")
        for ((entry, tag) in listOf("Films" to SOON_TAG, "Séries" to SOON_TAG, "Rechercher" to SEARCH_TAG)) {
            press(Remote.DOWN)
            awaitOnTheRail(entry)
            press(Remote.OK)
            awaitTag(tag)
            assertTrue("$entry keeps the window", has(INSET_TAG))
            back()
            awaitOnTheRail(entry)
            assertOneStream()
        }
        press(Remote.DOWN)
        awaitOnTheRail("Profil")
        press(Remote.OK)
        awaitFocus("Profil principal")
        compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        awaitNoDialog()
        awaitOnTheRail("Profil")
        press(Remote.DOWN, Remote.OK)
        awaitTag(SETTINGS_TAG)
        back()
        fromTheRailToTheList()
        awaitCursor("Delta")
        assertTrue(has(INSET_TAG))
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { !has(CHANNEL_LIST_TAG) }
        compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
        assertOneStream()
    }

    @Test
    fun thePagesToComeAskNothingOfTheSource() {
        start()
        press(Remote.LEFT, Remote.LEFT)
        awaitOnTheRail("TV")
        app.routes()
        for (entry in listOf("Films", "Séries")) {
            press(Remote.DOWN)
            awaitOnTheRail(entry)
            press(Remote.OK)
            awaitTag(SOON_TAG)
            compose.onNode(isFocused() and hasText(entry)).assertExists()
            press(Remote.LEFT)
            awaitOnTheRail(entry)
        }
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        assertEquals(emptyList<String>(), app.routes())
        fromTheRailToTheList()
        awaitCursor("Delta")
    }

    /** Whatever opened the rail: down to live where a channel plays, the question of leaving the app where none does. */
    @Test
    fun aLongBackGoesToLiveFromTheRailToo() {
        start()
        press(Remote.LEFT, Remote.LEFT)
        awaitOnTheRail("TV")
        holdBack()
        awaitTag(QUIT_DIALOG_TAG)
        awaitFocus("Quitter")
        press(Remote.LEFT, Remote.OK)
        awaitNoDialog()
        awaitOnTheRail("TV")
        press(Remote.RIGHT, Remote.RIGHT)

        watch()
        // Few, for the stream that sends nothing not to be given up and asked for again meanwhile.
        for (entry in listOf(0, 1, 5)) {
            fromTheLiveToTheGroups()
            press(Remote.LEFT)
            awaitOnTheRail("TV")
            repeat(entry) { press(Remote.DOWN) }
            // Under it, the page of the films.
            if (entry == 1) { press(Remote.OK); awaitTag(SOON_TAG); back(); awaitOnTheRail("Films") }
            holdBack()
            compose.waitUntil(TIMEOUT_MS) { !has(RAIL_TAG) }
            compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
            assertFalse(has(CHANNEL_LIST_TAG))
            assertFalse(has(SOON_TAG))
            assertFalse(has(QUIT_DIALOG_TAG))
            compose.mainClock.advanceTimeBy(1_000)
        }
        assertOneStream()
    }

    /** Held, Left goes from a channel to its group, from there to the rail, from there to the question, whose first answer stays: a press each. */
    @Test
    fun aPressHoweverLongGoesUpOneLevel() {
        start()
        tap(Key.DirectionLeft, 1_500)
        assertFalse(has(RAIL_TAG))
        compose.onNode(hasTestTag(CHANNEL_LIST_TAG)).assertIsFocused()
        tap(Key.DirectionLeft, 1_500)
        awaitOnTheRail("TV")
        assertFalse(has(QUIT_DIALOG_TAG))
        tap(Key.DirectionRight, 1_500)
        assertFalse(has(RAIL_TAG))
        press(Remote.RIGHT)
        awaitCursor("Delta")

        press(Remote.LEFT, Remote.LEFT, Remote.UP)
        tap(Key.DirectionCenter, 1_500)
        awaitFocus("Lecture")
        tap(Key.DirectionLeft, 1_500)
        awaitOnTheRail("Réglages")
        assertFalse(has(QUIT_DIALOG_TAG))
        tap(Key.DirectionLeft, 1_500)
        awaitTag(QUIT_DIALOG_TAG)
        awaitFocus("Annuler")
    }

    /** They are for the screens: the rail is left by its entries alone. */
    @Test
    fun theKeysOfTheGuideAndOfTheSearchDoNothingOnTheRail() {
        start()
        press(Remote.LEFT, Remote.LEFT)
        for (key in listOf(Key.Guide, Key.Search, Key.ChannelUp)) {
            tap(key)
            awaitOnTheRail("TV")
        }
        press(Remote.RIGHT, Remote.RIGHT)
        awaitCursor("Delta")
    }

    /** From the live, the list is not there under the search: the entry of the TV makes it, on what plays. */
    @Test
    fun theTvIsTheListOnWhatPlaysFromAScreenOpenedOverTheLive() {
        start()
        watch()
        tap(Key.Search)
        awaitTag(SEARCH_TAG)
        back()
        awaitOnTheRail("Rechercher")
        fromTheRailToTheList()
        awaitCursor("Delta")
        assertTrue(has(INSET_TAG))
        assertOneStream()
    }
}
