package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.live.Touch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** From one screen of the app to another while a channel plays: the one picture, the one stream, what is told over them and the way back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class ScreensTogetherTest : OpenedAppTest() {
    /** The one stream opened by [watch], neither stopped nor opened again; [pictures] is how many surfaces show it. */
    private fun assertPlaysOn(where: String, session: LiveSession<*>, pictures: Int) {
        assertEquals("$where: pictures", pictures, surfaces.size)
        assertSame("$where: the session", session, graph.live.session)
        assertEquals("$where: engines", 1, application.engines.size)
        assertEquals("$where: streams opened", 1, engine.preparations)
        assertEquals(where, PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun onePictureAndOneStreamFromOneScreenToAnother() {
        watch()
        val session = graph.live.session!!
        assertPlaysOn("TV", session, 1)
        openGuide()
        assertPlaysOn("guide", session, 1)
        goTo("Search")
        assertPlaysOn("search", session, 0)
        assertTrue("the bar names what plays: ${words()}", words().any { "Channel 1" in it })
        openGuide()
        assertPlaysOn("guide again", session, 1)
        goTo("TV")
        session.touched(Touch.ENTER_FULLSCREEN)
        compose.waitForIdle()
        assertPlaysOn("fullscreen", session, 1)
        goSmall()
        assertPlaysOn("small window", session, 1)
        comeBack()
        back()
        openGuide()
        goSmall()
        assertPlaysOn("small window from the guide", session, 1)
        comeBack()
        assertPlaysOn("back in the guide", session, 1)
    }

    @Test
    fun leftFromTheGuideThePictureAloneGoesOnThenTheGuideIsFoundAsItWas() {
        watch()
        openGuide()
        waitFor("the picture is on it") { opensByItself }
        compose.onNode(hasContentDescription("Group, ", substring = true)).performClick()
        compose.waitForIdle()
        val before = words()
        assertTrue("$before", "Groups" in before)
        val view = surface()
        assertTrue("a small picture, held in the guide", view.width in 1..200)

        goSmall()
        assertEquals("neither the grid nor its panel", emptyList<String>(), words())
        assertSame("the same surface", view, surface())
        assertEquals("the whole window", windowWidth(), view.width)
        assertTrue(view.keepScreenOn)

        comeBack()
        assertEquals(before, words())
        assertSame(view, surface())
    }

    private fun windowWidth() = activity.window.decorView.width

    @Test
    fun whereThePictureIsNotShownLeavingStopsTheChannel() {
        watch()
        goTo("Search")
        assertFalse("the search has no picture", opensByItself)
        controller.userLeaving().pause().stop()
        assertNull(graph.live.session)
        assertTrue("the engine is released", runCatching { engine.stop() }.isFailure)
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun theGuideOfAPhoneHeldSidewaysHasNoPictureToLeaveWith() {
        watch()
        graph.live.session!!.touched(Touch.OPEN_LIST)
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Guide") and hasClickAction()).performClick()
        compose.waitForIdle()
        assertEquals(0, surfaces.size)
        assertFalse(opensByItself)
        goTo("TV")
        waitFor("the picture is back") { opensByItself }
    }

    /** A programme of the second channel, on by now: its reminder is due. */
    private fun remind() {
        val start = Clock.System.now() + 2.hours
        runBlocking {
            val list = graph.data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!
            val channel = list.channels.entries.single { it.value.name == "Channel 2" }.key
            graph.data.remind(channel, ListedProgramme(start, start + 2.hours, "Night Film")).await()
        }
        application.ahead = 2.hours + 1.minutes
    }

    private fun isTold() = words().any { "Night Film" in it }

    @Test
    fun aReminderIsNotToldInTheSmallWindowAndItsChannelPlaysOnTheSameEngine() {
        remind()
        watch()
        val session = graph.live.session!!
        openGuide()
        waitFor("the reminder is told") { isTold() }

        goSmall()
        repeat(20) { compose.mainClock.advanceTimeBy(100); compose.waitForIdle() }
        assertEquals("the picture alone", emptyList<String>(), words())
        comeBack()
        waitFor("told once back") { isTold() }
        assertPlaysOn("under it", session, 1)

        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Watch").performClick()
        waitFor("its channel plays") { engine.item?.url == "http://stream.invalid/2" && engine.state.value == PlaybackState.Playing }
        assertSame("the same session", session, graph.live.session)
        assertEquals("the same engine", 1, application.engines.size)
        assertEquals("one stream after the other", 2, engine.preparations)
        assertEquals("one picture", 1, surfaces.size)
        compose.onNode(hasText("TV") and isSelected()).assertExists()
        assertFalse(isTold())
    }

    @Test
    fun backClosesWhatIsOverAScreenThenTheScreenThenTheApp() {
        watch()
        // The programmes of a channel, then the fullscreen over them.
        openMenuOf("Channel 1")
        compose.onNodeWithText("Programmes").performClick()
        compose.waitForIdle()
        assertTrue("${words()}", "Back" in words())
        graph.live.session!!.touched(Touch.ENTER_FULLSCREEN)
        compose.waitForIdle()
        back()
        assertFalse("the fullscreen first", graph.live.session!!.touch.value.fullscreen)
        waitFor("the programmes are still there") { "Back" in words() }
        back()
        assertFalse("then the programmes: ${words()}", "Back" in words())
        assertFalse(system.wentBehind)

        openGuide()
        compose.onNode(hasContentDescription("Group, ", substring = true)).performClick()
        compose.waitForIdle()
        back()
        assertFalse("the panel of the guide: ${words()}", "Groups" in words())
        assertTrue("the guide stays", words().any { it.startsWith("Group, ") })
        back()
        compose.onNode(hasText("TV") and isSelected()).assertExists()

        goTo("Search")
        back()
        compose.onNode(hasText("TV") and isSelected()).assertExists()

        goTo("Settings")
        compose.onNodeWithText("Profiles and sources").performClick()
        compose.onNodeWithText("Sources and guides").performClick()
        waitFor("the sources") { words().any { it.trim('\u2068', '\u2069') == "List" } }
        compose.onNodeWithText("\u2068List\u2069").performClick()
        compose.waitForIdle()
        assertFalse("the source alone: ${words()}", "Add a guide" in words())
        back()
        assertTrue("the list of the sources: ${words()}", "Add a guide" in words())
        back()
        assertTrue("their section: ${words()}", "Sources and guides" in words() && "Add a guide" !in words())
        back()
        assertTrue("what the settings hold: ${words()}", "List and guide" in words())
        compose.onNode(hasText("Settings") and isSelected()).assertExists()
        back()
        compose.onNode(hasText("TV") and isSelected()).assertExists()

        assertFalse(system.wentBehind)
        waitFor("the list") { "Fullscreen" in words() }
        back()
        assertTrue("the app, from the TV", system.wentBehind)
    }

    @Test
    fun theGuideSaysTodayNowAndTonightInWords() {
        watch()
        openGuide()
        assertTrue("${words()}", words().containsAll(listOf("Today", "Now", "Tonight")))
        val before = words().count { it == "Today" }
        compose.onNode(hasContentDescription("Today")).performClick()
        compose.waitForIdle()
        assertTrue("among the days: ${words()}", words().count { it == "Today" } > before)
    }
}
