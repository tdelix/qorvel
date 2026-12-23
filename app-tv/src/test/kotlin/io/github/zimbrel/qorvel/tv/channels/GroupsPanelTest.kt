package io.github.zimbrel.qorvel.tv.channels

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistName
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where the column of the groups is over the list, alone and after the main menu. One dp is one pixel here. */
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class GroupsPanelTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val source = ChannelListSource(
        onAir = { _, _ -> flowOf(OnAir.NOTHING) },
        programmes = { _, _ -> flowOf(emptyList()) },
        logoUrl = { null },
        logos = { FakeLogoLoader() },
        clock = object : Clock { override fun now() = SAMPLE_TIME },
        renderLevel = flowOf(RenderLevel.STANDARD),
        organizer = NOTHING_CHANGES,
    )

    private var activity: ActivityController<ComponentActivity>? = null

    private val samples = List(9) { ListedSample(it + 1, "Channel ${it + 1}", if (it < 5) "FR" else "BE", null) }

    private fun show(isRailOpen: Boolean, direction: LayoutDirection, textScale: Float, lists: ChannelLists = listsOf(samples), group: String? = null) {
        // The screen shown before would answer as well.
        activity?.pause()?.stop()?.destroy()
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        checkNotNull(activity).get().setContent {
            InterfaceLanguage("fr") {
                CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, textScale)) {
                    QorvelTheme {
                        Box {
                            ChannelListScreen(
                                lists, ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.GROUPS, Channel("s", "1"), group), source,
                                onPlay = { _, _ -> }, onClose = {}, inset = LIST_INSET, hasRemote = !isRailOpen,
                            )
                            if (isRailOpen) MainRail(RailEntry.TV, "Léa", RenderLevel.STANDARD, onOpen = {}, onScreen = {}, onQuit = {})
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** From the start of the screen, whichever side that is. */
    private fun sides(tag: String, direction: LayoutDirection): Pair<Float, Float> {
        val bounds: Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        return if (direction == LayoutDirection.Ltr) bounds.left to bounds.right else WIDTH - bounds.right to WIDTH - bounds.left
    }

    @Test
    fun theGroupsAreAtTheEdgeOrAfterTheMainMenuAndNeverOverTheWindow() {
        for (direction in LayoutDirection.entries) for (scale in listOf(1f, 2f)) {
            show(isRailOpen = false, direction, scale)
            assertEquals("$direction $scale", 0f to PANEL, sides(LIST_GROUPS_TAG, direction))
            assertEquals(0f to VEIL, sides(LIST_VEIL_TAG, direction))

            show(isRailOpen = true, direction, scale)
            val rail = sides(RAIL_TAG, direction)
            val groups = sides(LIST_GROUPS_TAG, direction)
            compose.onNodeWithTag(LIST_GROUPS_TAG).assertIsDisplayed()
            assertEquals("$direction $scale: one after the other", rail.second, groups.first, 0.5f)
            assertEquals(PANEL, groups.second - groups.first, 0.5f)
            val window = WIDTH - LIST_INSET.end.value - LIST_INSET.width.value
            assertTrue("$direction $scale: ${groups.second} over the window", groups.second <= window)
            assertTrue("the veil is over the window", sides(LIST_VEIL_TAG, direction).second <= window)
        }
    }

    /** One place at a time looks under the remote. */
    @Test
    fun theGroupIsNoLongerUnderTheRemoteOnceTheMainMenuHasIt() {
        show(isRailOpen = false, LayoutDirection.Ltr, 1f)
        assertEquals(1, compose.onAllNodesWithTag(LIST_CURSOR_TAG).fetchSemanticsNodes().size)
        show(isRailOpen = true, LayoutDirection.Ltr, 1f)
        assertEquals(0, compose.onAllNodesWithTag(LIST_CURSOR_TAG).fetchSemanticsNodes().size)
    }

    /** As long as a name may be; the others are cut on their line, and what is below still ends in the column. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theNameUnderTheRemoteIsWhole() {
        val names = List(24) { "Le sport du dimanche en famille, %02d".format(it).padEnd(PlaylistName.MAX_LENGTH, 'm') }
        val playlists = names.map { EffectivePlaylist(it, it, emptyList()) }
        for (scale in listOf(1f, 2f)) for (under in listOf(0, 5, 23)) {
            show(isRailOpen = false, LayoutDirection.Ltr, scale, listsOf(samples, playlists = playlists), playlists[under].key)
            val shown = names.filter { compose.onAllNodes(inColumn(it), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertEquals("$scale", listOf(names[under]), shown.filterNot(::isCut))
            assertTrue(shown.size > 3)
            val bottom = compose.onNodeWithTag(LIST_GROUPS_TAG).fetchSemanticsNode().boundsInRoot.bottom - ListGeometry.BOTTOM.value
            for (name in shown) {
                val line = compose.onNode(hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).fetchSemanticsNode()
                val end = line.positionInRoot.y + line.size.height
                assertTrue("$scale $name ends at $end, the column at $bottom", end <= bottom + 0.5f)
            }
        }
    }

    /** The name is also said beside the column. */
    private fun inColumn(name: String) = hasText(name) and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG))

    private fun isCut(name: String): Boolean {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNode(inColumn(name), useUnmergedTree = true).fetchSemanticsNode()
        compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
        return results.single().let { it.hasVisualOverflow || it.isLineEllipsized(it.lineCount - 1) }
    }

    @Test
    fun theChannelsEndBeforeTheWindow() {
        show(isRailOpen = false, LayoutDirection.Ltr, 1f)
        val window = WIDTH - LIST_INSET.end.value - LIST_INSET.width.value
        assertTrue(ListGeometry.CHANNELS_START.value + ListGeometry.CHANNELS_WIDTH.value <= window)
        assertEquals(1, compose.onAllNodesWithTag(CHANNEL_LIST_TAG).fetchSemanticsNodes().size)
    }

    private companion object {
        const val WIDTH = 960f
        const val PANEL = 180f
        const val VEIL = 480f
    }
}
