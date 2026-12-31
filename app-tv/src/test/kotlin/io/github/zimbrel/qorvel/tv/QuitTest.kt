package io.github.zimbrel.qorvel.tv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentDialog
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.sources.SOURCES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/** Back where nothing is left to close asks whether to leave the app, and never leads to the form of the sources. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class QuitTest : ProfilesAppTest() {

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT_MS) { has(tag) }

    private fun awaitQuestion() {
        awaitTag(QUIT_DIALOG_TAG)
        compose.onNode(hasText("Quitter QorveL ?")).assertExists()
    }

    private fun awaitInQuestion(text: String) = compose.waitUntilExactlyOneExists(isFocused() and inFront() and hasText(text), TIMEOUT_MS)

    /** Back where the question is: on its window. */
    private fun backOnTheQuestion() = compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }

    /** From a channel of the list to its group, then out of the list. */
    private fun backFromTheChannel() = leaveTheList(compose) { back() }

    private val seen = mutableListOf<String>()

    /** All the streams asked for so far: none is lost between two readings. */
    private fun links() = run { seen += app.routes(); seen.count { it == "/portal.php#create_link" } }

    /** From a channel of the list, the remote on « Ajouter une source » of the sources in the settings, then OK on it. */
    private fun addFromTheSettings() {
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
        awaitFocus("Portal")
        downTo("Ajouter une source")
        press(Remote.OK)
        awaitTag(ADDRESS_FIELD_TAG)
    }

    @Test
    fun backOnTheListAsksToLeaveAndCancelIsWhereTheRemoteStarts() {
        graph = app.start()
        showPortal()
        press(Remote.DOWN)
        awaitCursor("Epsilon")

        back()
        compose.waitForIdle()
        assertFalse("to its group first", has(QUIT_DIALOG_TAG))
        back()
        compose.waitForIdle()
        assertFalse("then to the rail", has(QUIT_DIALOG_TAG))
        assertTrue(has(RAIL_TAG))
        back()
        awaitQuestion()
        awaitInQuestion("Annuler")
        assertFalse(has(ADDRESS_FIELD_TAG))

        press(Remote.OK)
        awaitNoDialog()
        // On the rail, then on its group, where it was.
        assertTrue(has(RAIL_TAG))
        press(Remote.RIGHT, Remote.RIGHT)
        awaitCursor("Epsilon")
        compose.onNode(hasTestTag(CHANNEL_LIST_TAG)).assertIsFocused()
        assertFalse(isFinishing())
    }

    @Test
    fun backOnTheQuestionCancelsIt() {
        graph = app.start()
        showPortal()
        press(Remote.DOWN)
        backFromTheChannel()
        awaitQuestion()
        backOnTheQuestion()
        awaitNoDialog()
        // On the rail, then on its group, where it was.
        assertTrue(has(RAIL_TAG))
        press(Remote.RIGHT, Remote.RIGHT)
        awaitCursor("Epsilon")
        compose.onNode(hasTestTag(CHANNEL_LIST_TAG)).assertIsFocused()
        assertFalse(isFinishing())
    }

    /** Up and Down have nowhere to go: they would leave the window for the list under it. */
    @Test
    fun leftAndRightAloneGoFromOneAnswerToTheOther() {
        graph = app.start()
        showPortal()
        backFromTheChannel()
        awaitQuestion()
        awaitInQuestion("Annuler")
        press(Remote.UP)
        awaitInQuestion("Annuler")
        press(Remote.DOWN)
        awaitInQuestion("Annuler")
        press(Remote.RIGHT)
        awaitInQuestion("Quitter")
        press(Remote.UP)
        awaitInQuestion("Quitter")
        press(Remote.LEFT)
        awaitInQuestion("Annuler")
    }

    @Test
    fun leftPastTheAnswersCancels() {
        graph = app.start()
        showPortal()
        backFromTheChannel()
        awaitQuestion()
        press(Remote.RIGHT)
        awaitInQuestion("Quitter")
        press(Remote.LEFT)
        awaitInQuestion("Annuler")
        press(Remote.LEFT)
        awaitNoDialog()
        press(Remote.RIGHT)
        compose.onNode(hasTestTag(CHANNEL_LIST_TAG)).assertIsFocused()
        assertFalse(isFinishing())
    }

    /** Quitter ends the activity, Android 12 and later included where Back only puts it behind; nothing is asked of a provider from then on. */
    @Test
    fun quitEndsTheActivityAndTheAppAsksNothingMore() {
        graph = app.start()
        showPortal()
        backFromTheChannel()
        awaitQuestion()
        press(Remote.RIGHT, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isFinishing() }
        assertFalse("still in front", graph.inFront.value)
        // Returns at once: no stream is open.
        graph.streamGate.awaitClosed()
    }

    @Test
    fun overAChannelThatPlaysBackAsksToLeaveFromTheRailAndCancellingLeavesItPlaying() {
        graph = app.start()
        showPortal()
        // In the window: it plays, under the list.
        press(Remote.OK)
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { links() == 1 }
        awaitCursor("Delta")
        repeat(2) { back() }
        compose.waitUntil(TIMEOUT_MS) { has(RAIL_TAG) }
        assertFalse(has(QUIT_DIALOG_TAG))
        assertTrue(has(PLAYER_TAG))
        back()
        awaitQuestion()
        awaitInQuestion("Annuler")
        press(Remote.OK)
        awaitNoDialog()
        assertTrue(has(RAIL_TAG))
        assertTrue(has(PLAYER_TAG))
        assertEquals("the same stream", 1, links())
    }

    /** Whoever comes back to the app finds it as it was before the question. */
    @Test
    fun theQuestionGoesWhenTheAppGoesBehind() {
        graph = app.start()
        showPortal()
        backFromTheChannel()
        awaitQuestion()
        leaveAndComeBack()
        awaitNoDialog()
        press(Remote.RIGHT, Remote.RIGHT)
        awaitCursor("Delta")
        assertFalse(isFinishing())
    }

    /** No source yet: the form is the only screen, and Back on it asks to leave. */
    @Test
    fun atTheFirstLaunchBackOnTheFormAsksToLeaveAndCancelGivesItBackAsItWas() {
        graph = app.start()
        show()
        awaitTag(ADDRESS_FIELD_TAG)
        compose.onNode(hasTestTag(ADDRESS_FIELD_TAG)).performTextReplacement("http://list.invalid/tv.m3u")
        compose.onNode(hasTestTag(ADDRESS_FIELD_TAG)).assertIsFocused()

        back()
        awaitQuestion()
        press(Remote.OK)
        awaitNoDialog()
        compose.onNode(hasTestTag(ADDRESS_FIELD_TAG) and hasText("http://list.invalid/tv.m3u")).assertIsFocused()
        assertFalse(isFinishing())
    }

    /** Secrets lost: Back on their form gives the empty one beside the source, and Back on that one asks to leave. */
    @Test
    fun anEmptyFormWithNoListToGoBackToAsksToLeave() {
        graph = app.start(key = null)
        showPortal()
        close()
        graph = app.start(key = null)
        show()
        compose.waitUntilAtLeastOneExists(hasText("Cet appareil ne peut pas garder les identifiants", substring = true), TIMEOUT_MS)
        back()
        await("Sources enregistrées")
        assertFalse(has(QUIT_DIALOG_TAG))
        back()
        awaitQuestion()
    }

    @Test
    fun backOnTheFormOfASourceToAddGivesTheSourcesInTheSettingsAndTheListAsItWas() {
        graph = app.start()
        showPortal()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        addFromTheSettings()

        back()
        awaitTag(SOURCES_TAG)
        awaitFocus("Ajouter une source")
        assertFalse(has(QUIT_DIALOG_TAG))
        back()
        awaitFocus("Sources et guides")
        leaveSettings("Profils et sources")
        awaitCursor("Epsilon")
    }

    /** The stream stops for the form, and the channel plays again once back: one stream at a time all along. */
    @Test
    fun theChannelThatPlayedUnderTheSettingsPlaysAgainOnceBackFromTheForm() {
        graph = app.start()
        showPortal()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        press(Remote.OK)
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { links() == 1 }
        awaitCursor("Epsilon")
        addFromTheSettings()
        compose.waitUntil(TIMEOUT_MS) { !has(PLAYER_TAG) }

        back()
        awaitTag(SOURCES_TAG)
        awaitTag(PLAYER_TAG)
        awaitTag(INSET_TAG)
        compose.waitUntil(TIMEOUT_MS) { links() == 2 }
        compose.waitForIdle()
        assertEquals(2, links())
    }

    private fun dialogs() = compose.onAllNodes(isDialog()).fetchSemanticsNodes().size

    /**
     * Held over a channel that plays in the window above the list: it has the whole screen before Back is let go, without a stream more or
     * less, and nothing is asked. Held again there, the question opens, the remote on Quitter; Cancel gives the channel back.
     */
    @Test
    fun aLongBackOverAChannelThatPlaysGivesItTheScreenAndAsksToLeaveFromThere() {
        graph = app.start()
        showPortal()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        press(Remote.OK)
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { links() == 1 }

        val back = holdBack(release = false)
        compose.waitUntil(TIMEOUT_MS) { !has(CHANNEL_LIST_TAG) }
        letGoOf(back)
        assertFalse("the release opened the list again", has(CHANNEL_LIST_TAG))
        assertEquals(0, dialogs())
        compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()

        val again = holdBack(release = false)
        awaitQuestion()
        awaitInQuestion("Quitter")
        letGoOf(again)
        awaitInQuestion("Quitter")
        assertEquals(1, dialogs())

        press(Remote.LEFT, Remote.OK)
        awaitNoDialog()
        compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
        assertFalse(has(CHANNEL_LIST_TAG))
        compose.waitForIdle()
        assertEquals("no stream closed nor asked again", 1, links())
        assertFalse(isFinishing())
    }

    /** On the whole screen too; Back on the question gives the channel back, its screen as it was. */
    @Test
    fun aLongBackOnTheWholeScreenAsksToLeaveAndBackOnTheQuestionGivesTheChannelBack() {
        graph = app.start()
        showPortal()
        watchFullScreen { press(Remote.OK) }
        awaitTag(PLAYER_TAG)
        compose.waitUntil(TIMEOUT_MS) { !has(CHANNEL_LIST_TAG) }
        compose.waitUntil(TIMEOUT_MS) { links() == 1 }

        holdBack()
        awaitQuestion()
        awaitInQuestion("Quitter")
        assertFalse("the release opened no list under it", has(CHANNEL_LIST_TAG))
        backOnTheQuestion()
        awaitNoDialog()
        compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
        assertFalse(has(CHANNEL_LIST_TAG))
        compose.waitForIdle()
        assertEquals(1, links())
    }

    /** Where Back alone already asks, a long one asks once, and Quitter ends the app as the other way does. */
    @Test
    fun aLongBackOnTheListWithNothingPlayingAsksOnceAndQuitEndsTheApp() {
        graph = app.start()
        showPortal()
        holdBack()
        awaitQuestion()
        awaitInQuestion("Quitter")
        assertEquals(1, dialogs())
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isFinishing() }
        assertFalse("still in front", graph.inFront.value)
        graph.streamGate.awaitClosed()
    }

    /** The settings leave Back to the system; held there, it asks too, and the settings are as they were after Cancel. */
    @Test
    fun aLongBackInTheSettingsAsksToLeaveAndCancelGivesThemBack() {
        graph = app.start()
        showPortal()
        openSettings("Profils et sources")
        holdBack()
        awaitQuestion()
        awaitInQuestion("Quitter")
        press(Remote.LEFT, Remote.OK)
        awaitNoDialog()
        awaitFocus("Profils et sources")
        assertFalse(isFinishing())
    }

    /** Held, then Cancel: the screen is found as it was, the remote where it was. */
    private fun holdBackThenCancel() {
        holdBack()
        awaitQuestion()
        awaitInQuestion("Quitter")
        press(Remote.LEFT, Remote.OK)
        awaitNoDialog()
        assertFalse(isFinishing())
    }

    /** In the guide, its release does not close it. */
    @Test
    fun aLongBackInTheGuideAsksToLeaveAndLeavesItOpen() {
        graph = app.start()
        showPortal()
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.Guide) }
        awaitTag(GUIDE_TAG)
        holdBackThenCancel()
        assertTrue(has(GUIDE_TAG))
    }

    /** Deeper than a section of the settings, with nothing playing: the sources, given back as they were. */
    @Test
    fun aLongBackOnAScreenOfTheSettingsAsksToLeave() {
        graph = app.start()
        showPortal()
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
        awaitFocus("Portal")
        holdBackThenCancel()
        awaitFocus("Portal")
    }

    @Test
    fun aLongBackOnTheShortMenuAsksToLeave() {
        isMenuShort = true
        graph = app.start()
        showPortal()
        awaitFocus("Regarder")
        holdBackThenCancel()
        awaitFocus("Regarder")
    }

    /** At the first launch, what was typed stays. */
    @Test
    fun aLongBackOnTheFormOfTheFirstLaunchAsksToLeave() {
        graph = app.start()
        show()
        awaitTag(ADDRESS_FIELD_TAG)
        compose.onNode(hasTestTag(ADDRESS_FIELD_TAG)).performTextReplacement("http://list.invalid/tv.m3u")
        holdBackThenCancel()
        compose.onNode(hasTestTag(ADDRESS_FIELD_TAG) and hasText("http://list.invalid/tv.m3u")).assertIsFocused()
    }

    /** The question is read as it opens: its title is said, then the answer the remote is on. */
    @Test
    fun theQuestionOfALongBackIsReadAsItOpens() {
        graph = app.start()
        showPortal()
        holdBack()
        awaitQuestion()
        compose.onNode(hasText("Quitter QorveL ?")).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        awaitInQuestion("Quitter")
    }

    /**
     * Held on the question itself, Back is its own window's: it cancels the question, as a short one does, and never opens a second.
     * Held from the start, as anyone holding Back to leave would.
     */
    @Test
    fun aLongBackOnTheQuestionCancelsItAndOpensNoOther() {
        graph = app.start()
        showPortal()
        press(Remote.DOWN)
        backFromTheChannel()
        awaitQuestion()
        compose.runOnIdle {
            val question = checkNotNull(ShadowDialog.getLatestDialog().window)
            val at = SystemClock.uptimeMillis()
            listOf(0L, 500L).forEachIndexed { repeat, after ->
                question.callback.dispatchKeyEvent(KeyEvent(at, at + after, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, repeat))
            }
            question.callback.dispatchKeyEvent(KeyEvent(at, at + 700, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0))
        }
        awaitNoDialog()
        // On the rail, then on its group, where it was.
        assertTrue(has(RAIL_TAG))
        press(Remote.RIGHT, Remote.RIGHT)
        awaitCursor("Epsilon")
        assertFalse(isFinishing())
    }

    /** A source opened from the form is only that: the settings left before stay closed. */
    @Test
    fun aSourceOpenedFromTheFormShowsItsListAlone() {
        graph = app.start()
        showPortal()
        addFromTheSettings()
        compose.onNode(hasText("Portal") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        awaitCursor("Delta")
        assertFalse(has(SOURCES_TAG))
        assertEquals(0, compose.onAllNodes(isDialog()).fetchSemanticsNodes().size)
    }
}
