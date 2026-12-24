package io.github.zimbrel.qorvel.tv.guide

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_help
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import kotlin.time.Duration.Companion.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The guide beside its band: the groups, then the main menu in the same place, and nothing of the channels, of the title or of the help under it. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuideBandTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val band = ScreenBand.WIDTH.value

    /** What the help would take, in the size it is to have, beside the window: measured where it is composed. */
    private var helpLines = 0

    /** The one before, closed before the next is shown: two of them side by side would answer together. */
    private var shown: org.robolectric.android.controller.ActivityController<ComponentActivity>? = null

    private fun show(
        language: String = "fr",
        direction: LayoutDirection = LayoutDirection.Ltr,
        fontScale: Float = 1f,
        isUnderTheRail: Boolean = false,
        number: Int = 11,
        helpOf: ((String) -> Unit)? = null,
    ) {
        val lists = listsOf(GuideSamples.channels, favourites = listOf(12, 4))
        val source = guideSource()
        shown?.pause()?.stop()?.destroy()
        shown = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        shown!!.get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        Box {
                            GuideScreen(
                                lists, ChannelRanking.COUNTRY, GuideSamples.channel(number), null, source, onPlay = { _, _ -> }, onReplay = { _, _, _ -> }, onTop = {},
                                inset = GUIDE_INSET, hasRemote = !isUnderTheRail,
                            )
                            if (isUnderTheRail) MainRail(RailEntry.TV, "Léa", RenderLevel.STANDARD, onOpen = {}, onScreen = {}, onQuit = {}, isInBand = true, showsHelp = false)
                            helpOf?.let { Help(it) }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    /** Tells how many lines the help takes in 11.5 sp, in the room the guide gives it. */
    @Composable
    private fun Help(text: (String) -> Unit) {
        val measurer = rememberTextMeasurer()
        val style = cadranText(11.5.sp)
        val density = LocalDensity.current
        val room = with(density) { (960.dp - ScreenBand.WIDTH - 20.dp - (GUIDE_INSET.end + GUIDE_INSET.width + 30.dp)).roundToPx() }
        val line = helpWithArrows(Res.string.guide_help)
        helpLines = measurer.measure(line, style, constraints = Constraints(maxWidth = room)).lineCount
        text(line)
    }

    private fun sides(tag: String, direction: LayoutDirection): Pair<Float, Float> {
        val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        return if (direction == LayoutDirection.Ltr) bounds.left to bounds.right else 960f - bounds.right to 960f - bounds.left
    }

    /** Where it starts, from the start of the screen, whichever side that is. */
    private fun startOf(node: androidx.compose.ui.semantics.SemanticsNode, direction: LayoutDirection) =
        if (direction == LayoutDirection.Ltr) node.boundsInRoot.left else 960f - node.boundsInRoot.right

    @Test
    fun theGroupsAndTheMainMenuHaveTheSameBandAndNothingIsUnderIt() {
        for (direction in LayoutDirection.entries) for (scale in listOf(1f, 1.3f)) {
            show(direction = direction, fontScale = scale)
            assertEquals("$direction $scale", 0f to band, sides(GUIDE_BAND_TAG, direction))
            val title = compose.onNodeWithTag(GUIDE_TITLE_TAG).fetchSemanticsNode()
            assertTrue("$direction $scale: the title starts at ${startOf(title, direction)}", startOf(title, direction) >= band)
            val names = compose.onAllNodes(hasText("Hexa") or hasText("Info 24") or hasText("Stade+")).fetchSemanticsNodes()
            assertTrue(names.isNotEmpty())
            for (name in names) assertTrue("$direction $scale: ${name.boundsInRoot}", startOf(name, direction) >= band)

            show(direction = direction, fontScale = scale, isUnderTheRail = true)
            assertEquals("$direction $scale", 0f to band, sides(RAIL_TAG, direction))
            for (name in compose.onAllNodes(hasText("Hexa") or hasText("Info 24")).fetchSemanticsNodes()) assertTrue(startOf(name, direction) >= band)
        }
    }

    @Test
    fun theGridShowsTwoHoursAndAHalfAtOneHundredAndSixteenDpTheHalfHour() {
        assertEquals(150.minutes.inWholeMilliseconds, GUIDE_WINDOW_MS)
        show()
        val labels = listOf("20:00", "20:30", "21:00", "21:30", "22:00").map { compose.onNodeWithTag(GUIDE_TAG).let { _ ->
            compose.onAllNodes(hasText(it) and !hasAnyAncestor(hasTestTag(GUIDE_BAND_TAG))).fetchSemanticsNodes().first().boundsInRoot
        } }
        for ((before, after) in labels.zipWithNext()) assertEquals(SLOT_WIDTH.value, after.center.x - before.center.x, 1f)
        assertEquals("the first one over the start of the times", TIMES_START.value, labels.first().center.x, 1f)
        assertTrue("the last one is the last half hour", labels.last().center.x < 960f - TIMES_END.value)
    }

    /** The whole of it, on two lines at most, in each language and in large texts. */
    @Test
    fun theHelpFitsWholeOnTwoLines() {
        for (language in listOf("fr", "en", "nl", "de", "es")) for (scale in listOf(1f, 1.3f)) {
            show(language = language, fontScale = scale, helpOf = {})
            val layouts = mutableListOf<TextLayoutResult>()
            val node = compose.onNodeWithTag(GUIDE_HELP_TAG).fetchSemanticsNode()
            compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
            val layout = layouts.single()
            assertTrue("$language $scale: ${layout.lineCount} lines", layout.lineCount <= 2 && !layout.hasVisualOverflow)
            assertTrue("$language $scale: in 11.5 sp it takes $helpLines lines", helpLines <= 2)
        }
    }
}
