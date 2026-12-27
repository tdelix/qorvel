package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlin.time.toKotlinDuration

/** The screens beside the live one as the phone or the tablet is turned: each stays where it was, over the one stream. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h740dp-port", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class TurnTogetherTest : OpenedAppTest() {
    private val hour = SemanticsMatcher("an hour of the grid") { node -> node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text?.matches(Regex("\\d{1,2}:[03]0")) == true }

    /** As the days are said: "Sunday, 27 December 2026". */
    private val day = Regex("\\w+,? \\d{1,2} \\w+ \\d{4}")

    /** The app opens at [time] of its clock, whatever that of the machine says. */
    private fun opensAt(time: LocalTime) {
        val now = ZonedDateTime.now()
        val today = now.with(time)
        application.ahead = Duration.between(now, if (today < now) now.plusDays(1).with(time) else today).toKotlinDuration()
    }

    private fun turn(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        controller.configurationChange()
        compose.waitForIdle()
    }

    /** The first hour of the grid. */
    private fun from() = compose.onAllNodes(hour).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }.minBy { it.positionInRoot.x }.config[SemanticsProperties.Text].single().text

    private fun assertTheOneStream() {
        assertEquals("one engine", 1, application.engines.size)
        assertEquals("one stream", 1, engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    /**
     * It is where the viewer put it, a phone held sideways having no picture beside it. In the morning: late on the last day, the wider grid
     * reaches the end of the guide and starts earlier.
     */
    private fun theGuideStays(sideways: String, upright: String) {
        opensAt(LocalTime.of(10, 5))
        watch()
        val screen = activity
        openGuide()
        waitFor("the hours") { passes(); compose.onAllNodes(hour).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription("Today") and hasClickAction()).performClick()
        waitFor("the days") { words().any(day::matches) }
        val last = words().last(day::matches)
        compose.onNode((hasText(last) or hasContentDescription(last)) and hasClickAction()).performScrollTo().performClick()
        waitFor("the last of them") { passes(); words().filter(day::matches) == listOf(last) }
        val at = from()
        turn(sideways)
        waitFor("the same day") { passes(); last in words() && compose.onAllNodes(hour).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(at, from())
        assertTheOneStream()
        turn(upright)
        waitFor("the same day still") { passes(); last in words() }
        assertEquals(at, from())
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
