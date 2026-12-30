package io.github.zimbrel.qorvel.mobile

import android.util.Rational
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.ui.live.Touch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The app left and found again, its picture going on in the small window of the system, over a simulated engine and a local list. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class SmallWindowTest : OpenedAppTest() {
    @Test
    fun theSystemOpensItWhileThePictureMovesOnItsScreenAndNotOtherwise() {
        watch()
        assertTrue("it plays", opensByItself)
        assertEquals("the proportions of the picture", Rational(4, 3), system.said?.aspectRatio)
        assertNotNull("where it grows from", system.said?.sourceRectHint)

        graph.live.session!!.togglePause()
        compose.waitForIdle()
        assertFalse("paused", opensByItself)
        graph.live.session!!.togglePause()
        waitFor("resumed") { opensByItself }

        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        assertFalse("another screen than the picture's", opensByItself)
        compose.onNodeWithText("TV").performClick()
        waitFor("back on it") { opensByItself }

        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        assertFalse("the channel cannot be read", opensByItself)
        controller.userLeaving()
        assertEquals("the system does it, not the app", 0, system.asked)
    }

    @Test
    fun theSameStreamGoesOnInItAloneThenInTheFullscreenItLeft() {
        watch()
        graph.live.session!!.touched(Touch.ENTER_FULLSCREEN)
        graph.live.session!!.touched(Touch.TAP)
        compose.waitForIdle()
        assertTrue("the controls are over the picture: ${words()}", "Pause" in words())
        val view = surface()

        goSmall()
        assertEquals("the picture alone", emptyList<String>(), words())
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertTrue("the screen stays on", surface().keepScreenOn)
        assertFalse("nothing is refreshed", graph.mayUpdate.value)

        comeBack()
        assertTrue("the fullscreen is back", graph.live.session!!.touch.value.fullscreen)
        assertTrue(graph.mayUpdate.value)
        graph.live.session!!.touched(Touch.LEAVE_FULLSCREEN)
        compose.waitForIdle()
        waitFor("the list") { words().none { it.startsWith("Preparing") } }
        val screen = words()
        assertTrue("the menu and the controls: $screen", screen.containsAll(listOf("Settings", "Pause")))

        goSmall()
        assertEquals("neither the menu nor the list", emptyList<String>(), words())
        comeBack()
        // The list is read again.
        waitFor("the screen of before: $screen") { words() == screen }

        assertSame("one surface", view, surface())
        assertEquals("one engine", 1, application.engines.size)
        assertEquals("opened once", 1, engine.preparations)
    }

    @Test
    fun itsOneCommandIsThePause() {
        watch()
        goSmall()
        assertEquals(listOf("Pause"), system.said?.actions?.map { it.title.toString() })

        touch("Pause")
        assertTrue(graph.live.session!!.state.value.paused)
        touch("Play")
        assertFalse(graph.live.session!!.state.value.paused)
        assertEquals(1, application.engines.size)
    }

    @Test
    fun aChannelThatFailsInItIsSaidWithoutAButtonNobodyCanTouch() {
        watch()
        goSmall()
        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        assertEquals("why, and nothing else", 1, words().size)
        comeBack()
        assertTrue("${words()}", "Try again" in words())
    }

    /** The size of the window comes with it, too short for a menu under the picture: all of it changes at once. */
    @Test
    fun openedFromTheGuideInItsOwnSizeItKeepsThePictureAndTheStream() {
        watch()
        openGuide()
        waitFor("the picture is in the guide") { surfaces.isNotEmpty() && opensByItself }
        val view = surface()
        RuntimeEnvironment.setQualifiers("w140dp-h180dp")
        controller.configurationChange()
        goSmall()
        moment()
        assertEquals("the picture alone", emptyList<String>(), words())
        assertSame("the same picture", view, surface())
        RuntimeEnvironment.setQualifiers("w360dp-h740dp")
        controller.configurationChange()
        comeBack()
        waitFor("the guide is back") { words().any { it.startsWith("Group, ") } }
        assertSame("the same picture still", view, surface())
        assertEquals("one stream", 1, engine.preparations)
    }

    /** The guide would be drawn in it, with nothing to play. */
    @Test
    fun openedFromTheGuideItPlaysAgainOnceTheScreenWentDark() {
        watch()
        openGuide()
        waitFor("the picture is in the guide") { surfaces.isNotEmpty() && opensByItself }
        goSmall()
        moment()
        controller.stop()
        assertNull(graph.live.session)
        controller.restart()
        waitFor("it plays again") { application.engines.size == 2 && engine.state.value == PlaybackState.Playing }
        moment()
        assertEquals("the picture alone", emptyList<String>(), words())
        assertEquals("one stream", 1, engine.preparations)
    }

    /** Hidden by a parent on another device: it plays on until the screen goes dark, and does not come back. */
    @Test
    fun aChannelHiddenSinceDoesNotPlayAgainOnceTheScreenWentDark() {
        watch()
        openGuide()
        waitFor("the picture is in the guide") { surfaces.isNotEmpty() && opensByItself }
        goSmall()
        val channel = graph.live.session!!.state.value.channel
        assertEquals(GestureEnd.Done, runBlocking { graph.data.organize(OrganizeGesture.HideChannel(channel)).await() })
        moment()
        controller.stop()
        controller.restart()
        waitFor("nothing is left to show in it") { activity.isFinishing }
        moment()
        assertNull(graph.live.session)
        assertNull(graph.live.last)
        assertEquals("nothing is asked for", 1, application.engines.size)
    }

    @Test
    fun pinnedToTheScreenAForgottenChannelIsPaused() {
        watch()
        system.isPinned = true
        repeat(2) {
            graph.leave()
            compose.waitForIdle()
            assertTrue("paused, and not played again", graph.live.session!!.state.value.paused)
            assertEquals(PlaybackState.Paused, engine.state.value)
        }
        graph.live.session!!.togglePause()
        waitFor("no longer pinned, the window may open again") { opensByItself }
    }

    /** The system takes its time to stop the activity whose window closed: the next one is there by then. */
    @Test
    fun anActivityStoppedLateTakesNothingFromTheNextOne() {
        watch()
        goSmall()
        graph.leave()
        val former = controller
        system.isSmall = false
        open()
        waitFor("the next one plays") { application.engines.size == 2 && engine.state.value == PlaybackState.Playing }
        former.stop().destroy()
        moment()
        assertTrue(graph.inFront.value)
        assertEquals(PlaybackState.Playing, engine.state.value)
        graph.leave()
        assertTrue("it leaves the one in front", system.wentBehind)
        controller.pause().stop().destroy()
        system.wentBehind = false
        graph.leave()
        assertFalse("an activity that is gone is not kept", system.wentBehind)
    }

    /** The window closed, the screen off, the app stopped by the system: the activity is stopped, whatever stopped it. */
    @Test
    fun onceItIsClosedNothingPlaysNorListens() {
        watch()
        goSmall()
        val pause = system.said!!.actions.last().actionIntent
        controller.stop()
        compose.waitForIdle()
        assertNull("no session", graph.live.session)
        assertTrue("the engine is released", runCatching { engine.stop() }.isFailure)
        assertFalse("it does not open again by itself", opensByItself)

        pause.send()
        ShadowLooper.idleMainLooper(10, TimeUnit.MINUTES)
        assertNull(graph.live.session)
        assertEquals(1, application.engines.size)
        assertEquals(1, engine.preparations)
    }

    @Test
    fun backLeavesTheAppWithoutIt() {
        watch()
        activity.onBackPressedDispatcher.onBackPressed()
        assertTrue(system.wentBehind)
        assertFalse("refused before the app goes behind", opensByItself)
        controller.pause().stop()
        assertNull(graph.live.session)
        compose.waitForIdle()

        controller.restart().resume()
        waitFor("it plays") { application.engines.size == 2 && engine.state.value == PlaybackState.Playing }
        waitFor("offered again once the app is back") { opensByItself }
    }

    @Test
    fun whatStopsAForgottenChannelClosesItToo() {
        watch()
        goSmall()
        graph.leave()
        assertNull("nothing plays from then on", graph.live.session)
        assertTrue("the window closes with the activity", activity.isFinishing)
    }

    @Test
    fun aDeviceWithoutItIsToldNothingAndTheChannelStops() {
        offers(false)
        watch()
        controller.userLeaving().pause().stop()
        assertNull(system.said)
        assertNull(graph.live.session)
    }

    @Test
    @Config(sdk = [26])
    fun beforeAndroid12TheAppAsksForItAsTheViewerLeaves() {
        watch()
        graph.live.session!!.togglePause()
        compose.waitForIdle()
        controller.userLeaving()
        assertEquals("paused", 0, system.asked)

        graph.live.session!!.togglePause()
        waitFor("it plays again") { engine.state.value == PlaybackState.Playing }
        compose.waitForIdle()
        controller.userLeaving()
        assertEquals("it plays", 1, system.asked)

        SystemOfTheActivity.refuses = true
        controller.userLeaving().pause().stop()
        assertEquals("asked, and refused", 2, system.asked)
        assertNull("the channel stops, the app does not crash", graph.live.session)
    }

    @Test
    @Config(sdk = [24])
    fun android7LeavesAsBefore() {
        watch()
        controller.userLeaving().pause().stop()
        assertNull(graph.live.session)
        assertTrue(runCatching { engine.stop() }.isFailure)
    }

    @Test
    fun aPictureTooWideOrTooHighTakesTheNearestProportionsTheSystemAllows() {
        assertEquals(Rational(16, 9), SmallWindow.proportionsOf(VideoSize(1920, 1080)))
        assertEquals(Rational(239, 100), SmallWindow.proportionsOf(VideoSize(3000, 1000)))
        assertEquals(Rational(100, 239), SmallWindow.proportionsOf(VideoSize(1000, 3000)))
    }
}
