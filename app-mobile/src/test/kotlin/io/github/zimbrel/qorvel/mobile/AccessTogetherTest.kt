package io.github.zimbrel.qorvel.mobile

import android.provider.Settings
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a screen reader reaches in the guide and the search, what large texts leave of the hours, and where the keyboard leaves the app. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "en-rUS-w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class AccessTogetherTest : OpenedAppTest() {
    private val start = Clock.System.now() - 10.minutes

    override suspend fun SourceRegistry.addList(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(if (request.url.encodedPath.endsWith(".xml")) guide() else LIST).build()
        }
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
    }

    private fun guide(): String {
        fun at(time: Instant) = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(time.toEpochMilliseconds())) + " +0000"
        return """<?xml version="1.0" encoding="UTF-8"?><tv><channel id="a.invalid"><display-name>A</display-name></channel>""" +
            """<programme start="${at(start)}" stop="${at(start + 2.hours)}" channel="a.invalid"><title>Night Film</title></programme></tv>"""
    }

    private fun addGuide() = runBlocking {
        val guide = graph.data.guides.await().add(server.url("/g.xml").toString())
        graph.data.guides.await().link(graph.data.sources.await().all().single().id, guide, GuideOrigin.MANUAL)
        graph.data.guideImporter.await().import(guide)
    }

    private val playsIt = SemanticsMatcher("it plays a channel") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Watch" }

    private fun reached(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().size

    @Test
    fun whatIsUnderAPanelOfTheGuideIsNotReached() {
        watch()
        openGuide()
        waitFor("the lines") { passes(); reached(playsIt) == 2 }
        compose.onNode(hasContentDescription("Group, ", substring = true)).performClick()
        compose.waitForIdle()
        assertTrue("the panel: ${words()}", "Groups" in words())
        assertEquals("the channels under it", 0, reached(playsIt))
        assertEquals("the commands under it", 0, reached(hasContentDescription("Group, ", substring = true)))
        back()
        assertEquals("found again", 2, reached(playsIt))
    }

    @Test
    fun whatIsUnderTheSheetOfAProgrammeFoundIsNotReached() {
        addGuide()
        watch()
        goTo("Search")
        waitFor("the field") { reached(hasSetTextAction()) > 0 }
        compose.onNode(hasSetTextAction()).performTextInput("Night")
        val found = hasText("Night Film", substring = true) and hasClickAction()
        waitFor("it is found") { passes(); reached(found) == 1 }
        compose.onNode(found).performClick()
        waitFor("its sheet") { "Close" in words() }
        assertEquals("what was found", 0, reached(found))
        assertEquals("the field", 0, reached(hasSetTextAction()))
        back()
        assertEquals("found again", 1, reached(found))
    }

    @Test
    @Config(qualifiers = "en-rUS-w600dp-h960dp")
    fun thePictureOverTheGuideSaysWhatPlays() {
        watch()
        openGuide()
        val picture = SemanticsMatcher("it leads to the picture") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Back to the channel" }
        waitFor("the picture") { reached(picture) == 1 }
        assertEquals("named", 1, reached(picture and hasContentDescription("Lumo 1", substring = true)))
    }

    @Test
    fun aTextWithTooFewLettersIsSaidToBeTooShort() {
        watch()
        goTo("Search")
        waitFor("the field") { reached(hasSetTextAction()) > 0 }
        compose.onNode(hasSetTextAction()).performTextInput("a -")
        repeat(10) { passes() }
        compose.waitForIdle()
        assertTrue("it says why nothing is looked for: ${words()}", words().any { it.startsWith("Type at least two letters") })
    }

    @Test
    fun theHoursOfTheGuideNeverOverlapInTheLargestTexts() {
        Settings.System.putString(application.contentResolver, Settings.System.TIME_12_24, "12")
        RuntimeEnvironment.setFontScale(2f)
        // The longest hours: two figures each.
        application.ahead = (10 - Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).mod(24).hours
        watch()
        openGuide()
        val hour = SemanticsMatcher("an hour") { node -> node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.singleOrNull()?.text?.matches(Regex("\\d{1,2}:[03]0\\W?[AP]M")) == true }
        waitFor("the hours") { passes(); reached(hour) > 2 }
        val placed = compose.onAllNodes(hour).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }
        val line = placed.minOf { it.positionInRoot.y }
        val shown = placed.filter { it.positionInRoot.y == line }.map { it.positionInRoot.x to it.size.width }.sortedBy { it.first }
        assertTrue("$shown", shown.size > 1)
        shown.zipWithNext { (x, width), (next, _) -> assertTrue("$shown", x + width <= next) }
    }

    @Test
    fun theKeyboardLeavesTheAppItsRoom() {
        open()
        val asked = application.packageManager.getActivityInfo(activity.componentName, 0).softInputMode
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE, asked and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)
    }

    @Test
    fun whatIsFoundHasTheRoomOfTheMenuWhileTheKeyboardShows() {
        watch()
        goTo("Search")
        waitFor("the field") { reached(hasSetTextAction()) > 0 }
        compose.onNode(hasSetTextAction()).performTextInput("lum")
        waitFor("it is found") { passes(); words().any { "Lumo 2" in it } }
        assertTrue("the menu: ${words()}", "Guide" in words() && "Back to the channel" in words())
        keyboard(300)
        waitFor("the menu goes") { "Guide" !in words() }
        assertTrue("${words()}", "Back to the channel" !in words())
        waitFor("what was found") { passes(); words().any { "Lumo 2" in it } }
        keyboard(0)
        waitFor("the menu is back") { "Guide" in words() && "Back to the channel" in words() }
    }

    private fun keyboard(height: Int) {
        val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height)).setVisible(WindowInsetsCompat.Type.ime(), height > 0).build()
        compose.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(activity.window.decorView, insets) }
        compose.waitForIdle()
    }

    @Test
    fun anActivityThatIsGoneIsNotHeld() {
        open()
        val leave = graph.leave
        controller.pause().stop().destroy()
        assertNotSame("what it left behind", leave, graph.leave)
    }

    private companion object {
        const val LIST = "#EXTM3U\n#EXTINF:-1 tvg-id=\"a.invalid\" group-title=\"News\",Lumo 1\nhttp://stream.invalid/1\n#EXTINF:-1 group-title=\"News\",Lumo 2\nhttp://stream.invalid/2\n"
    }
}
