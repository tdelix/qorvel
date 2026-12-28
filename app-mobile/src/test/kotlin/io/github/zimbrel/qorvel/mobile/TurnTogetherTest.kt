package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.Calendar
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The screens beside the live one as the phone or the tablet is turned: each stays where it was, over the one stream. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h740dp-port", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class TurnTogetherTest : OpenedAppTest() {
    private val hour = SemanticsMatcher("an hour of the grid") { node -> node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text?.matches(Regex("\\d{1,2}:[03]0")) == true }

    /** As the days are said: "Sunday, 27 December 2026". */
    private val day = Regex("\\w+,? \\d{1,2} \\w+ \\d{4}")

    private fun turn(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        controller.configurationChange()
        compose.waitForIdle()
    }

    /** The first hour of the grid. */
    private fun from() = compose.onAllNodes(hour).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }.minBy { it.positionInRoot.x }.config[SemanticsProperties.Text].single().text

    /** How far the grid is from the first hour of the guide, and how far it goes, in pixels. */
    private fun place() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and hasAnyDescendant(hour))
        .fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].let { it.value() to it.maxValue() }

    private fun assertTheOneStream() {
        assertEquals("one engine", 1, application.engines.size)
        assertEquals("one stream", 1, engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    /** The app is opened at [hour]:[minute] on the clock of the device, whenever the test runs. */
    private fun watchAt(hour: Int, minute: Int) {
        val real = Calendar.getInstance()
        val wanted = (real.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            if (before(real)) add(Calendar.DAY_OF_MONTH, 1)
        }
        application.ahead = (wanted.timeInMillis - real.timeInMillis).milliseconds
        watch()
    }

    /** The guide is put on its last day, at the time it is. */
    private fun goToTheLastDay(): String {
        openGuide()
        waitFor("the hours") { passes(); compose.onAllNodes(hour).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription("Today") and hasClickAction()).performClick()
        waitFor("the days") { words().any(day::matches) }
        val last = words().last(day::matches)
        compose.onNode((hasText(last) or hasContentDescription(last)) and hasClickAction()).performScrollTo().performClick()
        waitFor("the last of them") { passes(); words().filter(day::matches) == listOf(last) }
        return last
    }

    /** It is where the viewer put it, a phone held sideways having no picture beside it. */
    private fun theGuideStays(sideways: String, upright: String) = turnsAndComesBack(sideways, upright, 15, 0) { at -> assertEquals(at, from()) }

    /** Held sideways the grid shows more hours, and there is none after the last one: it ends there, and starts earlier for it. */
    private fun theEndOfTheGuideStays(sideways: String, upright: String, hour: Int, minute: Int) = turnsAndComesBack(sideways, upright, hour, minute) { at ->
        val (place, end) = place()
        assertEquals("it ends with the guide", end, place, 1f)
        assertNotEquals("it starts earlier", at, from())
    }

    /** The guide is where it was once the device is held as it was, [sidewaysFrom] being told the hour it started at meanwhile. */
    private fun turnsAndComesBack(sideways: String, upright: String, hour: Int, minute: Int, sidewaysFrom: (String) -> Unit) {
        watchAt(hour, minute)
        val screen = activity
        val last = goToTheLastDay()
        val at = from()
        val place = place()
        assertTrue("there is more to come: $place", place.first < place.second - 1f)
        turn(sideways)
        waitFor("the same day") { passes(); last in words() && compose.onAllNodes(this.hour).fetchSemanticsNodes().isNotEmpty() }
        sidewaysFrom(at)
        assertTheOneStream()
        turn(upright)
        waitFor("the same day still") { passes(); last in words() }
        assertEquals(at, from())
        assertEquals("to the minute", place, place())
        compose.onNode(hasText("Guide") and isSelected()).assertExists()
        assertTheOneStream()
        assertSame(screen, activity)
    }

    @Test
    fun theGuideOfAPhoneStaysWhereItWas() = theGuideStays("en-rGB-w740dp-h360dp-land", "en-rGB-w360dp-h740dp-port")

    @Test
    @Config(qualifiers = "en-rGB-w600dp-h960dp-port")
    fun theGuideOfATabletStaysWhereItWas() = theGuideStays("en-rGB-w960dp-h600dp-land", "en-rGB-w600dp-h960dp-port")

    @Test
    fun lateInTheEveningTheGuideOfAPhoneComesBackWhereItWas() = theEndOfTheGuideStays("en-rGB-w740dp-h360dp-land", "en-rGB-w360dp-h740dp-port", 22, 45)

    @Test
    @Config(qualifiers = "en-rGB-w600dp-h960dp-port")
    fun lateInTheEveningTheGuideOfATabletComesBackWhereItWas() = theEndOfTheGuideStays("en-rGB-w960dp-h600dp-land", "en-rGB-w600dp-h960dp-port", 21, 38)

    @Test
    fun theSearchKeepsItsTextAndTheSettingsTheirPage() {
        watch()
        goTo("Search")
        waitFor("the field") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("Channel 2")
        turn("en-rGB-w740dp-h360dp-land")
        waitFor("what was typed") { passes(); compose.onAllNodes(hasSetTextAction() and hasText("Channel 2")).fetchSemanticsNodes().size == 1 }
        turn("en-rGB-w360dp-h740dp-port")
        goTo("Settings")
        compose.onNode(hasText("List and guide") and hasClickAction()).performClick()
        compose.waitForIdle()
        // As wide as a tablet, then as narrow again.
        turn("en-rGB-w960dp-h600dp-land")
        assertTrue("${words()}", "Channel numbers" in words() && "Appearance" in words())
        turn("en-rGB-w360dp-h740dp-port")
        assertTrue("${words()}", "Channel numbers" in words() && "Appearance" !in words())
        assertTheOneStream()
    }

    /** As high as a finger needs, and as wide to it, whatever is drawn of it. */
    @Test
    fun whatIsTouchedIsLargeEnoughForAFinger() {
        watch()
        waitFor("the list") { "Channel 2" in words() }
        assertLarge("the TV")
        openGuide()
        assertLarge("the guide")
        goTo("Search")
        assertLarge("the search")
        goTo("Settings")
        assertLarge("the settings")
        listOf("Playback", "Organise", "List and guide", "Appearance", "Buttons and gestures", "Profiles and sources", "Application").forEach {
            press(it)
            assertLarge(it)
            back()
        }
        listOf(
            "Organise" to "Hidden items", "Appearance" to "Colours", "Appearance" to "App language", "Playback" to "Audio language", "Playback" to "Subtitles", "Playback" to "Automatic stop",
            "Profiles and sources" to "Profiles", "Profiles and sources" to "Sources and guides",
        ).forEach { (page, under) ->
            press(page)
            press(under)
            assertLarge(under)
            back()
            back()
        }
    }

    private fun press(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        moment()
    }

    private fun assertLarge(where: String) {
        moment()
        val finger = 48 * activity.resources.displayMetrics.density
        // What is scrolled out of the window is not touched.
        val nodes = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced && !it.boundsInRoot.isEmpty }
        assertTrue(where, nodes.isNotEmpty())
        val small = nodes.filter { it.size.height < finger || it.touchBoundsInRoot.width < finger }
        assertEquals(where, emptyList<String>(), small.map { "${it.size} ${it.config.getOrNull(SemanticsProperties.Text)} ${it.config.getOrNull(SemanticsProperties.ContentDescription)}" })
    }
}
