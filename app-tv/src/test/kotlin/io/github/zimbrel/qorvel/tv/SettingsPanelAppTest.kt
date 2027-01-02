package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TITLE_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.settings.REMOTE_TABLE_TAG
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.sources.SOURCES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The panel of the settings over the screen it was opened from: that screen stays as it is, and what plays plays on. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class SettingsPanelAppTest : ProfilesAppTest() {
    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)

    @After
    fun letGo() {
        connections?.close()
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitOn(tag: String) = compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(tag), TIMEOUT_MS)

    private fun awaitOnTheRail(entry: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(entry) and hasAnyAncestor(hasTestTag(RAIL_TAG)), TIMEOUT_MS)

    private fun tap(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** Delta and Epsilon, their streams held open through the relay. */
    private fun start() {
        graph = app.start()
        connections = WatchedConnections(app.server.port)
        app.answer("/play") { app.heldStream() }
        showPortal()
        app.answer("/portal.php#create_link", """{"js":{"cmd":"ffmpeg ${relay.url("/play")}"}}""")
    }

    private fun playInTheWindow() {
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(PLAYER_TAG) && relay.openNow() == 1 }
    }

    private fun assertOneStream() = assertEquals("opened so far, open now", 1 to 1, relay.openedSoFar() to relay.openNow())

    @Test
    fun theListUnderThePanelIsNotComposedAgain() {
        start()
        playInTheWindow()
        assertSeen(LIST, OF_THE_LIST) { press(Remote.DOWN) }
        toTheSettings()
        assertLeftAlone(LIST, OF_THE_LIST)
        assertOneStream()
    }

    @Test
    fun theGuideUnderThePanelIsNotComposedAgain() {
        start()
        assertSeen(GUIDE, OF_THE_GUIDE) {
            tap(Key.Guide)
            awaitOn(GUIDE_TAG)
        }
        repeat(2) { back() }
        awaitOnTheRail("TV")
        press(Remote.UP, Remote.UP)
        assertLeftAlone(GUIDE, OF_THE_GUIDE)
        back()
        awaitOn(GUIDE_TAG)
    }

    @Test
    fun theSearchUnderThePanelIsNotComposedAgain() {
        start()
        val isFound = hasText("Delta") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and hasAnyAncestor(hasTestTag(SEARCH_TAG))
        assertSeen(SEARCH, OF_THE_SEARCH) {
            tap(Key.Search)
            awaitOn(SEARCH_TEXT_TAG)
            compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement("delta")
            compose.waitUntilExactlyOneExists(isFound, TIMEOUT_MS)
        }
        back()
        awaitOnTheRail("Rechercher")
        press(Remote.DOWN)
        assertLeftAlone(SEARCH, OF_THE_SEARCH)
        back()
        awaitOn(SEARCH_TEXT_TAG)
        compose.onNode(isFound).assertExists()
    }

    /** As a fast thumb has them, before anything is drawn: the remote is on the first entry of the section it was brought to, never nowhere. */
    private fun pressAtOnce(vararg keys: Remote) {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNode(isFocused()).performKeyInput {
            keys.forEach {
                keyDown(it.key)
                keyUp(it.key)
            }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun aSectionEnteredInTheFrameItIsReachedIsTheOneThatShows() {
        start()
        openSettings()
        pressAtOnce(Remote.DOWN, Remote.RIGHT)
        awaitFocus("Éléments masqués")
        press(Remote.DOWN, Remote.LEFT)
        awaitFocus("Rangement")
    }

    @Test
    fun anArrowInTheFrameASectionIsEnteredDoesNotLeaveIt() {
        start()
        openSettings()
        pressAtOnce(Remote.RIGHT, Remote.DOWN)
        awaitFocus("Sous-titres")
        press(Remote.LEFT)
        awaitFocus("Lecture")
        // From an end of the sections too.
        pressAtOnce(Remote.RIGHT, Remote.UP)
        awaitFocus("Sous-titres")
        press(Remote.LEFT)
        awaitFocus("Lecture")
        pressAtOnce(Remote.RIGHT, Remote.LEFT, Remote.DOWN)
        awaitFocus("Rangement")
    }

    /** The picture stays in the window of the list; a page has it where it leaves it room, and gives it back. */
    @Test
    fun thePictureMovesForAPageAlone() {
        start()
        playInTheWindow()
        val inTheList = picture()
        openSettings("Boutons et gestes")
        assertEquals("under the panel", inTheList, picture())
        press(Remote.RIGHT)
        awaitFocus("Aide des gestes")
        assertEquals("under a section", inTheList, picture())
        downTo("Rôle des boutons")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(REMOTE_TABLE_TAG) }
        assertNotEquals("on a page", inTheList, picture())
        back()
        awaitFocus("Rôle des boutons")
        assertEquals("back in the section", inTheList, picture())
        leaveSettings("Boutons et gestes")
        awaitCursor("Delta")
        assertEquals("in the list", inTheList, picture())
        assertTrue(has(INSET_TAG))
        assertOneStream()
    }

    /** Another ranking makes the guide anew under the panel: Back is still for the panel, then the guide is on the channel it was on. */
    @Test
    fun theGuideFollowsTheRankingChosenOverIt() {
        start()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        tap(Key.Guide)
        awaitOn(GUIDE_TAG)
        repeat(2) { back() }
        awaitOnTheRail("TV")
        press(Remote.UP, Remote.UP, Remote.OK)
        awaitFocus("Lecture")
        toSection("Liste et guide")
        press(Remote.RIGHT)
        downTo(RANKING)
        press(Remote.OK)
        awaitFocus("En cours")
        downTo("Thème")
        press(Remote.OK)
        awaitNoDialog()
        awaitFocus(RANKING)
        back()
        awaitFocus("Liste et guide")
        back()
        awaitOn(GUIDE_TAG)
        assertFalse(has(SETTINGS_TAG))
        // Without a programme, the title is the name of the channel.
        compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_TITLE_TAG) and hasText("Epsilon"), TIMEOUT_MS)
    }

    /** From the form of a source, the settings are again over the guide they were opened from. */
    @Test
    fun theFormOfASourceGivesTheGuideUnderTheSettingsBack() {
        start()
        tap(Key.Guide)
        awaitOn(GUIDE_TAG)
        repeat(2) { back() }
        awaitOnTheRail("TV")
        press(Remote.UP, Remote.UP, Remote.OK)
        awaitFocus("Lecture")
        toSection("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(SOURCES_TAG) }
        downTo("Ajouter une source")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { !has(SOURCES_TAG) }
        back()
        awaitFocus("Ajouter une source")
        back()
        awaitFocus("Sources et guides")
        back()
        awaitFocus("Profils et sources")
        back()
        awaitOn(GUIDE_TAG)
        assertFalse(has(CHANNEL_LIST_TAG))
    }

    /** A finger beside the panel closes it, and touches nothing of the screen under it. */
    @Test
    fun aTouchBesideThePanelClosesIt() {
        start()
        openSettings("Apparence")
        press(Remote.RIGHT)
        awaitFocus("Couleurs")
        compose.onNode(hasTestTag(SETTINGS_TAG)).performTouchInput { click(Offset(width * 0.4f, height * 0.5f)) }
        fromTheGroupsToAChannel()
        awaitCursor("Delta")
        assertEquals("nothing was played", 0, relay.openedSoFar())
    }

    /** No arrow goes out of the panel but the one that goes back. */
    @Test
    fun theArrowsStayInThePanel() {
        start()
        openSettings()
        press(Remote.RIGHT)
        awaitFocus("Sous-titres")
        press(Remote.RIGHT, Remote.UP)
        awaitFocus("Sous-titres")
        repeat(8) { press(Remote.DOWN) }
        awaitFocus("Écran au démarrage")
        press(Remote.RIGHT)
        awaitFocus("Écran au démarrage")
        press(Remote.LEFT)
        awaitFocus("Lecture")
    }

    private companion object {
        const val LIST = "io.github.zimbrel.qorvel.tv.channels."
        const val GUIDE = "io.github.zimbrel.qorvel.tv.guide."
        const val SEARCH = "io.github.zimbrel.qorvel.tv.search."
        val OF_THE_LIST = setOf("ChannelsColumn", "Lines", "Line", "ChannelRow", "OnAirLine", "ProgrammesColumn", "ProgrammeLine")
        val OF_THE_GUIDE = setOf("GuideLine", "ChannelCell", "Programmes", "Programme", "Header", "NowLine")
        val OF_THE_SEARCH = setOf("TextLine", "FoundColumn", "FoundChannelsColumn")
    }
}
