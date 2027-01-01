package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.live.Touch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The app on a phone held sideways: the whole picture, the drawer with its menu and its list, the turn and Back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w740dp-h360dp-land", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class SidewaysTogetherTest : OpenedAppTest() {
    private val touch get() = graph.live.session!!.touch.value

    private fun tap(matcher: SemanticsMatcher) {
        compose.onNode(matcher).performClick()
        compose.waitForIdle()
    }

    private fun openDrawer() {
        graph.live.session!!.touched(Touch.OPEN_LIST)
        waitFor("the channels") { "Channel 2" in words() }
    }

    private fun turn(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        controller.configurationChange()
        compose.waitForIdle()
    }

    @Test
    fun thePictureIsAloneWithoutTheMenuNorTheList() {
        watch()
        val content = activity.window.decorView
        assertFalse("${words()}", "Settings" in words())
        assertFalse("Channel 2" in words())
        assertEquals("as high as the window", content.height, surface().height)
        assertEquals("in its own proportions, none of it cut", content.height * 768 / 576, surface().width)
    }

    /** What the screen reader finds with the controls away: the way to the channels, and the picture that shows the controls. */
    @Test
    fun theChannelsAreInReachWithTheControlsAway() {
        watch()
        graph.live.session!!.touched(Touch.CONTROLS_TIMEOUT)
        compose.waitForIdle()
        assertFalse("${words()}", "Pause" in words())
        compose.onNode(hasContentDescription("Channels") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the drawer") { touch.list && "Channel 2" in words() }
        compose.onNode(hasContentDescription("Close") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertFalse(touch.list)
        compose.onNode(hasContentDescription("Channel 1", substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue("${words()}", "Pause" in words())
    }

    @Test
    fun aChannelChosenInTheDrawerPlaysAndClosesIt() {
        watch()
        val session = graph.live.session
        tap(hasContentDescription("Channels") and hasClickAction())
        waitFor("the channels") { "Channel 2" in words() }
        tap(hasText("Channel 2") and hasClickAction())
        waitFor("it plays") { engine.item?.url == "http://stream.invalid/2" && engine.state.value == PlaybackState.Playing }
        assertFalse(touch.list)
        assertSame(session, graph.live.session)
        assertEquals("one engine", 1, application.engines.size)
        assertEquals("one stream after the other", 2, engine.preparations)
    }

    @Test
    fun theMenuOfTheDrawerLeadsToTheOtherScreensAndBackToTheWholePicture() {
        watch()
        openDrawer()
        tap(hasContentDescription("Guide") and hasClickAction())
        assertTrue("the guide has its own menu: ${words()}", "Settings" in words())
        goTo("TV")
        assertFalse(touch.list)
        assertFalse("${words()}", "Settings" in words())
        assertEquals("the stream was opened once", 1, engine.preparations)
    }

    @Test
    fun backClosesTheDrawerThenLeaves() {
        watch()
        openDrawer()
        back()
        assertFalse(touch.list)
        assertFalse(system.wentBehind)
        back()
        assertTrue(system.wentBehind)
    }

    /** The system takes the finger for its own gesture: what was begun is forgotten. */
    @Test
    fun aGestureTheSystemTakesOpensNothing() {
        watch()
        compose.onNode(isRoot()).performTouchInput {
            down(Offset(centerX, centerY))
            repeat(10) { moveBy(Offset(-30f, 0f)) }
            cancel()
        }
        compose.waitForIdle()
        assertFalse(touch.list)
        compose.onNode(isRoot()).performTouchInput {
            down(Offset(centerX, centerY))
            repeat(10) { moveBy(Offset(-30f, 0f)) }
            up()
        }
        compose.waitForIdle()
        assertTrue("let go by the viewer, it does", touch.list)
    }

    @Test
    fun theTurnOpensNoStreamAndKeepsTheListAndTheFullscreen() {
        watch()
        val view = surface()
        openDrawer()
        turn("w360dp-h740dp-port")
        assertFalse(touch.list)
        assertTrue("the menu is back: ${words()}", "Settings" in words())
        assertSame("the same picture", view, surface())
        waitFor("the list is under the picture, its group open") { "Channel 2" in words() }
        graph.live.session!!.touched(Touch.ENTER_FULLSCREEN)
        turn("w740dp-h360dp-land")
        assertFalse("no fullscreen to leave sideways: ${words()}", "Leave fullscreen" in words())
        assertEquals("from the top of the window to its bottom", 0 to activity.window.decorView.height, pictureHeights())
        turn("w360dp-h740dp-port")
        assertTrue(touch.fullscreen)
        assertEquals("one engine", 1, application.engines.size)
        assertEquals("one stream", 1, engine.preparations)
        assertSame("the same picture still", view, surface())
    }

    /** The window has its new size before its new layout: the picture under the menu is then too high for it, for a moment. */
    @Test
    @Config(qualifiers = "w360dp-h740dp-port")
    fun turnedFromUprightThePictureIsWhole() {
        watch()
        turn("w740dp-h360dp-land")
        assertEquals("from the top of the window to its bottom", 0 to activity.window.decorView.height, pictureHeights())
    }

    @Test
    fun theSmallWindowShowsThePictureAloneAndTheDrawerIsFoundAgain() {
        watch()
        openDrawer()
        goSmall()
        assertEquals(emptyList<String>(), words())
        comeBack()
        waitFor("the drawer") { "Channel 2" in words() }
        assertEquals(1, engine.preparations)
    }

    private fun assertRail() = assertTrue("${words()}", "Settings" in words())

    /** Under the picture, over it, and when it fails; the guide has none. */
    @Test
    @Config(qualifiers = "w360dp-h740dp-port")
    fun uprightTheWaysToTheNeighboursAreBesideThePause() {
        watch()
        fun assertThere(where: String) = assertTrue("$where: ${words()}", words().containsAll(listOf("Previous channel", "Pause", "Next channel")))
        assertThere("under the picture")
        openGuide()
        assertEquals("in the guide", emptyList<String>(), words().filter { it == "Next channel" || it == "Previous channel" })
        goTo("TV")
        graph.live.session!!.touched(Touch.ENTER_FULLSCREEN)
        graph.live.session!!.touched(Touch.TAP)
        compose.waitForIdle()
        assertTrue("${words()}", "Leave fullscreen" in words())
        assertThere("in the fullscreen")
        engine.fail(PlaybackError.FORMAT)
        waitFor("it fails") { "Try again" in words() }
        assertThere("once it fails")
    }

    /** Sideways they are over the picture; a message with buttons sends them to its bottom, still in reach. */
    @Test
    fun sidewaysTheWaysToTheNeighboursAreInReachWhateverPlays() {
        watch()
        assertTrue("${words()}", words().containsAll(listOf("Previous channel", "Pause", "Next channel", "Channels")))
        engine.fail(PlaybackError.FORMAT)
        waitFor("it fails") { "Try again" in words() }
        assertTrue("${words()}", words().containsAll(listOf("Previous channel", "Next channel")))
    }

    @Test
    fun withoutAnyChannelTheMenuStays() {
        runBlocking { graph.data.sources.await().all().forEach { graph.data.sources.await().delete(it.id) } }
        open()
        waitFor("the screen without a source") { words().any { "Add" in it } }
        assertRail()
    }
}
