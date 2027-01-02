package io.github.zimbrel.qorvel.tv

import android.os.SystemClock
import android.view.KeyEvent
import android.view.Window
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.groups.GROUPS_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_GROUPS_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_SHEET_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TITLE_TAG
import io.github.zimbrel.qorvel.tv.live.BANNER_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.live.OPEN_BANNER_TAG
import io.github.zimbrel.qorvel.tv.live.QUALITIES_TAG
import io.github.zimbrel.qorvel.tv.menu.SHORT_MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.LEAVE_SELECTION_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.reminders.REMINDER_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.settings.REMINDERS_TAG
import io.github.zimbrel.qorvel.tv.settings.GESTURE_HELP_TAG
import io.github.zimbrel.qorvel.tv.settings.REMOTE_TABLE_TAG
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.sources.SOURCES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/**
 * Back held gives what plays the whole screen from wherever the remote is, on the connection already open; with nothing playing it asks
 * whether to leave the app. The stream comes through a relay that sees its connection as a provider would. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class LongBackToLiveTest : ProfilesAppTest() {

    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)

    @After
    fun closeRelay() {
        connections?.close()
    }

    /** Alpha and Beta with their guide, the remote on Alpha in the list, nothing playing. */
    private fun open(hasTwoQualities: Boolean = false) {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        fun programme(channel: String, title: String) =
            """<programme start="${now.minusMinutes(90).format(XMLTV)}" stop="${now.plusMinutes(60).format(XMLTV)}" channel="$channel"><title>$title</title><desc>About $title</desc></programme>"""
        graph = app.start()
        connections = WatchedConnections(app.server.port)
        listOf("/alpha.ts", "/alpha-hd.ts", "/beta.ts").forEach { app.answer(it) { app.heldStream() } }
        app.answer(
            "/list.m3u",
            "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\",Alpha\n${relay.url("/alpha.ts")}\n" +
                (if (hasTwoQualities) "#EXTINF:-1 tvg-id=\"one.fr\",Alpha HD\n${relay.url("/alpha-hd.ts")}\n" else "") +
                "#EXTINF:-1 tvg-id=\"two.fr\",Beta\n${relay.url("/beta.ts")}\n",
        )
        app.answer("/guide.xml", """<tv><channel id="one.fr"/><channel id="two.fr"/>${programme("one.fr", "Journal")}${programme("two.fr", "Magazine")}</tv>""")
        show(app.address("/list.m3u"))
        if (!isMenuShort) {
            // The line of two qualities is named after the one it plays.
            compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Alpha", substring = true), TIMEOUT_MS)
            compose.waitUntilExactlyOneExists(hasText("Journal") and hasText("En direct"), TIMEOUT_MS)
        }
    }

    /** Alpha plays in the window above the list. */
    private fun play() {
        press(Remote.OK)
        awaitPlaying()
        awaitTag(INSET_TAG)
    }

    private val seen = mutableListOf<String>()

    /** Its connection is open, and what it asked for has come: it is not to be taken for one more request later. */
    private fun awaitPlaying() = compose.waitUntil(TIMEOUT_MS) { seen += app.routes(); relay.openNow() == 1 && seen.any { it.endsWith(".ts") } }

    private fun openAndPlay() {
        open()
        play()
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT_MS) { has(tag) }

    private fun dialogs() = compose.onAllNodes(isDialog()).fetchSemanticsNodes().size

    private fun tap(keyCode: Int) {
        compose.onAllNodes(isFocused() and inFront()).onLast().performKeyInput { pressKey(Key(keyCode)) }
        compose.waitForIdle()
    }

    /** Back on the picture until [tag] shows, one after the other: two in a row would stop the channel. */
    private fun backUntil(tag: String) = repeat(2) {
        if (has(tag)) return@repeat
        back()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun Window.held(at: Long, vararg after: Long) = after.forEach {
        callback.dispatchKeyEvent(KeyEvent(at, at + it, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, (it / 50).toInt()))
    }

    /** Back held on the dialog in front, then on the window of the app once the dialog is gone, as the system gives it; not let go yet. */
    private fun holdBackOnTheDialog(): Long {
        val at = compose.runOnIdle {
            SystemClock.uptimeMillis().also { checkNotNull(ShadowDialog.getLatestDialog().window).held(it, 0, 450, 500) }
        }
        compose.waitForIdle()
        compose.runOnIdle { window().held(at, 550, 600) }
        compose.waitForIdle()
        return at
    }

    /** The picture alone, with its banner. */
    private fun isLiveAlone() = COVERS.none(::has) && dialogs() == 0 && has(PLAYER_TAG) && has(BANNER_TAG)

    /** Back held by [hold] gives the whole screen before it is let go, whose release does nothing more, on the same connection. */
    private fun goesToLive(hold: () -> Long = { holdBack(release = false) }) {
        val opened = relay.openedSoFar()
        app.routes()
        val back = hold()
        compose.waitUntil(TIMEOUT_MS) { isLiveAlone() }
        compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
        letGoOf(back)
        assertTrue("its release is one more Back", isLiveAlone())
        compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
        assertEquals("a stream more or less", opened to 1, relay.openedSoFar() to relay.openNow())
        assertEquals("asked of the provider", emptyList<String>(), app.routes())
        assertFalse(isFinishing())
    }

    private fun asksToLeave(hold: () -> Unit = { holdBack() }) {
        hold()
        awaitTag(QUIT_DIALOG_TAG)
        compose.waitUntilExactlyOneExists(isFocused() and inFront() and hasText("Quitter"), TIMEOUT_MS)
        assertEquals(1, dialogs())
    }

    private fun openGuide() {
        tap(RemoteKeys.GUIDE)
        awaitGuide()
    }

    private fun awaitGuide() = compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_TITLE_TAG) and hasText("Journal"), TIMEOUT_MS)

    private fun openSearch() {
        tap(RemoteKeys.SEARCH)
        awaitTag(SEARCH_TEXT_TAG)
    }

    private fun changeRemote(context: RemoteContext, action: RemoteAction) = runBlocking {
        graph.changeRemote({ it.copy(mapping = RemoteMapping(mapOf(KeyBinding(context, RED, Gesture.SHORT) to action))) }).await()
        compose.waitForIdle()
    }

    @Test
    fun fromTheListAndItsGroups() {
        openAndPlay()
        press(Remote.DOWN)
        awaitCursor("Beta")
        goesToLive()
        tap(KeyEvent.KEYCODE_DPAD_LEFT)
        awaitCursor("Alpha")
        press(Remote.LEFT)
        goesToLive()
    }

    @Test
    fun fromTheMenuOfAChannel() {
        openAndPlay()
        holdOk()
        awaitTag(MENU_TAG)
        goesToLive()
    }

    @Test
    fun fromTheGuideItsSheetAndItsGroups() {
        openAndPlay()
        openGuide()
        goesToLive()

        tap(KeyEvent.KEYCODE_DPAD_RIGHT)
        // Read, and not only open: until then nothing is under the remote for OK to show the sheet of.
        awaitGuide()
        holdOk()
        awaitTag(GUIDE_SHEET_TAG)
        goesToLive()

        tap(KeyEvent.KEYCODE_DPAD_RIGHT)
        // Left as well: it leads to the groups from a line that was read.
        awaitGuide()
        repeat(20) { if (!has(GUIDE_GROUPS_TAG)) press(Remote.LEFT) }
        assertTrue(has(GUIDE_GROUPS_TAG))
        goesToLive()
    }

    /** Given the whole screen from the guide, a channel has it open again on Back; not once a long one closed it. */
    @Test
    fun theGuideItWasLeftFromIsForgotten() {
        openAndPlay()
        openGuide()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { !has(GUIDE_TAG) }
        backUntil(GUIDE_TAG)
        awaitTag(GUIDE_TAG)
        goesToLive()
        backUntil(CHANNEL_LIST_TAG)
        awaitTag(CHANNEL_LIST_TAG)
        assertFalse(has(GUIDE_TAG))
        assertTrue(has(PLAYER_TAG))
    }

    @Test
    fun fromTheSearchItsTabsItsLinesAndTheSheetOfAProgramme() {
        openAndPlay()
        openSearch()
        goesToLive()

        val find = {
            openSearch()
            compose.onNode(hasTestTag(SEARCH_TEXT_TAG)).performTextReplacement("maga")
            compose.waitUntil(TIMEOUT_MS) {
                compose.mainClock.advanceTimeBy(50)
                compose.onAllNodes(hasText("Magazine")).fetchSemanticsNodes().isNotEmpty()
            }
            press(Remote.DOWN)
        }
        find()
        goesToLive()
        find()
        press(Remote.DOWN)
        awaitCursor("Magazine")
        goesToLive()
        find()
        press(Remote.DOWN, Remote.OK)
        awaitTag(GUIDE_SHEET_TAG)
        goesToLive()
    }

    @Test
    fun fromTheSettingsAndTheirScreens() {
        openAndPlay()
        openSettings()
        goesToLive()

        tap(KeyEvent.KEYCODE_DPAD_LEFT)
        awaitCursor("Alpha")
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
        awaitTag(SOURCES_TAG)
        goesToLive()

        tap(KeyEvent.KEYCODE_DPAD_LEFT)
        awaitCursor("Alpha")
        openSettings("Boutons et gestes")
        press(Remote.RIGHT)
        downTo("Rôle des boutons")
        press(Remote.OK)
        awaitTag(REMOTE_TABLE_TAG)
        goesToLive()
    }

    /** What the help says of a long Back holds on the help itself. */
    @Test
    fun fromTheHelpOfTheRemote() {
        openAndPlay()
        openSettings("Boutons et gestes")
        press(Remote.OK, Remote.OK)
        awaitTag(GESTURE_HELP_TAG)
        goesToLive()
    }

    /** Apart from the others: the stream sends nothing, and would be opened again after a while. */
    @Test
    fun fromTheScreensOfTheGuideAndTheListInTheSettings() {
        openAndPlay()
        for ((section, line, tag) in listOf(Triple("Liste et guide", "Rappels", REMINDERS_TAG), Triple("Rangement", "Corriger les groupes", GROUPS_TAG))) {
            openSettings(section)
            press(Remote.RIGHT)
            downTo(line)
            press(Remote.OK)
            awaitTag(tag)
            goesToLive()
            tap(KeyEvent.KEYCODE_DPAD_LEFT)
            awaitCursor("Alpha")
        }
    }

    /** A channel watched from the guide of the short menu plays in the window beside the menu, once the guide is closed. */
    @Test
    fun fromTheShortMenu() {
        isMenuShort = true
        open()
        awaitFocus("Regarder")
        press(Remote.DOWN, Remote.OK)
        // Its programmes are read by then: nothing else is asked of the provider later.
        awaitGuide()
        press(Remote.OK)
        awaitPlaying()
        // To the groups of the guide, then out of it.
        repeat(2) { back() }
        awaitTag(SHORT_MENU_TAG)
        goesToLive()
    }

    /** The window closes as by Cancel, the PIN opening nothing. */
    @Test
    fun fromThePinOfAChildsProfile() {
        open()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Alpha")
        play()
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
        awaitPin()
        goesToLive(::holdBackOnTheDialog)
        assertFalse(has(PIN_FIELD_TAG))
        assertFalse(has(SOURCES_TAG))
    }

    @Test
    fun fromTheProfiles() {
        openAndPlay()
        openProfiles("Profil principal")
        goesToLive(::holdBackOnTheDialog)
    }

    /** Over the whole screen, closing the window is already the way back: nothing is asked. */
    @Test
    fun fromTheProfilesOverTheWholeScreen() {
        openAndPlay()
        changeRemote(RemoteContext.LIVE, RemoteAction.SWITCH_PROFILE)
        goesToLive()
        tap(RED)
        awaitFocus("Profil principal")
        val back = holdBackOnTheDialog()
        compose.waitUntil(TIMEOUT_MS) { dialogs() == 0 }
        letGoOf(back)
        assertEquals(0, dialogs())
        assertFalse(has(CHANNEL_LIST_TAG))
        compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
        // From the picture itself, the next one asks.
        asksToLeave()
        assertEquals(1, relay.openedSoFar())
    }

    /** The value the remote was on is not chosen, nor what was asked done. */
    @Test
    fun fromAValueToChooseAndAQuestionWhichChangeNothing() {
        openAndPlay()
        val before = runBlocking { graph.idleStop.first() }
        openSettings("Lecture")
        press(Remote.RIGHT)
        repeat(12) { if (compose.onAllNodes(isFocused() and hasText(IDLE_STOP, substring = true)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { dialogs() == 1 }
        press(Remote.UP)
        goesToLive(::holdBackOnTheDialog)
        assertEquals(before, runBlocking { graph.idleStop.first() })

        tap(KeyEvent.KEYCODE_DPAD_LEFT)
        awaitCursor("Alpha")
        openSettings("Boutons et gestes")
        changeRemote(RemoteContext.LIVE, RemoteAction.SWITCH_PROFILE)
        press(Remote.RIGHT)
        repeat(12) { if (compose.onAllNodes(isFocused() and hasText("Boutons d’origine")).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { dialogs() == 1 }
        goesToLive(::holdBackOnTheDialog)
        assertEquals(RemoteAction.SWITCH_PROFILE, graph.remote.value.mapping.actionFor(RemoteContext.LIVE, RED, Gesture.SHORT))
    }

    @Test
    fun fromTheQuestionBeforeGivingUpASelection() {
        openAndPlay()
        choose("Sélectionner plusieurs")
        // Two are ticked: one is given up without a question.
        press(Remote.DOWN, Remote.OK)
        back()
        awaitTag(LEAVE_SELECTION_TAG)
        goesToLive(::holdBackOnTheDialog)
    }

    @Test
    fun fromAReminder() {
        openAndPlay()
        remind("Beta")
        goesToLive(::holdBackOnTheDialog)
    }

    /** From Android 16, the system calls back as Back is let go, on the picture by then: no list opens. */
    @Test
    fun theCallOfTheSystemForTheReleaseIsNoBackOnThePicture() {
        openAndPlay()
        val callBack = { at: Long -> at.also { back() } }
        goesToLive { callBack(holdBack(release = false)) }
        tap(KeyEvent.KEYCODE_DPAD_LEFT)
        awaitCursor("Alpha")
        openProfiles("Profil principal")
        goesToLive { callBack(holdBackOnTheDialog()) }
        // The next Back is the picture's again.
        backUntil(CHANNEL_LIST_TAG)
        awaitTag(CHANNEL_LIST_TAG)
    }

    @Test
    fun aKeyGivenTheWayBackToLiveDoesTheSameInTheGuideAndAShortBackStillClosesOneThingAtATime() {
        openAndPlay()
        changeRemote(RemoteContext.GUIDE, RemoteAction.BACK_TO_LIVE)
        openGuide()
        holdOk()
        awaitTag(GUIDE_SHEET_TAG)
        tap(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(TIMEOUT_MS) { !has(GUIDE_SHEET_TAG) }
        assertTrue(has(GUIDE_TAG))
        holdOk()
        awaitTag(GUIDE_SHEET_TAG)
        goesToLive { SystemClock.uptimeMillis().also { tap(RED) } }
    }

    /** The picture has the screen already, whatever the live screen shows over it. */
    @Test
    fun overThePictureItAsksToLeaveWhateverTheBannerShows() {
        open(hasTwoQualities = true)
        play()
        goesToLive()
        val asksAndGoesOn = {
            asksToLeave()
            press(Remote.LEFT, Remote.OK)
            awaitNoDialog()
            compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
        }
        asksAndGoesOn()
        press(Remote.OK)
        if (!has(OPEN_BANNER_TAG)) press(Remote.OK)
        awaitTag(OPEN_BANNER_TAG)
        asksAndGoesOn()
        assertTrue("found as it was", has(OPEN_BANNER_TAG))
        back()
        compose.waitUntil(TIMEOUT_MS) { !has(OPEN_BANNER_TAG) }
        asksAndGoesOn()
        holdOk()
        awaitTag(QUALITIES_TAG)
        asksToLeave()
        assertEquals(1, relay.openedSoFar())
    }

    /** The quality that plays gets a line of its own: OK on the line it was chosen for plays that line, and not the picture that is there. */
    @Test
    fun theLineOfAQualityPutApartPlaysItsOwn() {
        open(hasTwoQualities = true)
        play()
        assertTrue("the best one", seen.last { it.endsWith(".ts") } == "/alpha-hd.ts")
        goesToLive()
        holdOk()
        awaitTag(QUALITIES_TAG)
        press(Remote.DOWN, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { seen += app.routes(); seen.last { it.endsWith(".ts") } == "/alpha.ts" && relay.openNow() == 1 }
        runBlocking {
            val other = graph.channelLists().filterNotNull().first().channels.values.single { it.variants.size == 2 }.variants.last()
            of(inUse()).setAlone(Delivered(other.channel, "Alpha", null), isAlone = true)
        }
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.channelLists().filterNotNull().first().channels.size == 3 } }
        backUntil(CHANNEL_LIST_TAG)
        awaitTag(CHANNEL_LIST_TAG)
        press(Remote.RIGHT)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { seen += app.routes(); seen.last { it.endsWith(".ts") } == "/alpha-hd.ts" && relay.openNow() == 1 }
        assertTrue("in the window: it was not there", has(INSET_TAG))
    }

    @Test
    fun withNothingPlayingItAsksToLeaveFromTheSearchAndTheMenuOfAChannel() {
        open()
        openSearch()
        asksToLeave()
        press(Remote.LEFT, Remote.OK)
        awaitNoDialog()
        assertTrue("found as it was", has(SEARCH_TAG))
        back()
        fromTheRailToTheList()
        awaitCursor("Alpha")
        holdOk()
        awaitTag(MENU_TAG)
        asksToLeave()
    }

    /** The window closes first, and the question is asked once, over what was under it. */
    @Test
    fun withNothingPlayingItAsksToLeaveFromAWindowToo() {
        open()
        openProfiles("Profil principal")
        val back = holdBackOnTheDialog()
        asksToLeave { compose.runOnIdle { checkNotNull(ShadowDialog.getLatestDialog().window).callback.dispatchKeyEvent(KeyEvent(back, back + 700, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0)) } }
        press(Remote.LEFT, Remote.OK)
        awaitNoDialog()
        awaitFocus("Profil principal")
        assertFalse(isFinishing())
    }

    private fun remind(name: String) {
        runBlocking {
            val channel = graph.channelLists().filterNotNull().first().channels.entries.single { it.value.name == name }.key
            val time = Clock.System.now()
            graph.reminders(inUse()).set(channel, ListedProgramme(time - 10.minutes, time + 50.minutes, "Magazine")).await()
        }
        awaitTag(REMINDER_TAG)
        // A key pressed just as it comes is no answer.
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
    }

    private companion object {
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
        val RED = RemoteKeys.COLOURS.first()
        const val IDLE_STOP = "Arrêt automatique"
        val COVERS = listOf(CHANNEL_LIST_TAG, GUIDE_TAG, GUIDE_SHEET_TAG, SEARCH_TAG, SETTINGS_TAG, SOURCES_TAG, REMOTE_TABLE_TAG, GESTURE_HELP_TAG, GROUPS_TAG, REMINDERS_TAG, SHORT_MENU_TAG, MENU_TAG, INSET_TAG)
    }
}
