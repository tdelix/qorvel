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
import androidx.compose.ui.test.isSelected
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
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.overlay.PlaylistName
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun show(isRailOpen: Boolean, direction: LayoutDirection, textScale: Float, lists: ChannelLists = listsOf(samples), group: String? = null, language: String = "fr") {
        // The screen shown before would answer as well.
        activity?.pause()?.stop()?.destroy()
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        checkNotNull(activity).get().setContent {
            InterfaceLanguage(language) {
                CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, textScale)) {
                    QorvelTheme {
                        Box {
                            ChannelListScreen(
                                lists, ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.GROUPS, Channel("s", "1"), group), source,
                                onPlay = { _, _ -> }, onClose = {}, inset = LIST_INSET, hasRemote = !isRailOpen,
                            )
                            if (isRailOpen) MainRail(RailEntry.TV, "Léa", RenderLevel.STANDARD, onOpen = {}, onScreen = {}, onQuit = {}, isInBand = true)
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

    /** Whatever the band shows, it has the same place and the channels keep theirs, right after it. */
    @Test
    fun theGroupsAndTheMainMenuHaveTheSameBand() {
        for (direction in LayoutDirection.entries) for (scale in listOf(1f, 2f)) {
            show(isRailOpen = false, direction, scale)
            assertEquals("$direction $scale", 0f to BAND, sides(LIST_GROUPS_TAG, direction))
            val channel = compose.onNode(channelRow("Channel 1")).fetchSemanticsNode().boundsInRoot
            show(isRailOpen = true, direction, scale)
            assertEquals("$direction $scale", 0f to BAND, sides(RAIL_TAG, direction))
            assertEquals("$direction $scale", channel, compose.onNode(channelRow("Channel 1")).fetchSemanticsNode().boundsInRoot)
            assertTrue(if (direction == LayoutDirection.Ltr) channel.left > BAND else channel.right < WIDTH - BAND)
        }
    }

    /** Where the room is kept, it is the text that grows less in the largest texts. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun noNameOfTheMainMenuIsCutInTheBand() {
        for (language in TRANSLATED_LANGUAGES) for (scale in listOf(1f, 1.15f, 2f)) {
            show(isRailOpen = true, LayoutDirection.Ltr, scale, language = language)
            val names = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and hasAnyAncestor(hasTestTag(RAIL_TAG)), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                val results = mutableListOf<TextLayoutResult>()
                compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
                results.single()
            }
            assertTrue("$language", names.size >= RailEntry.entries.size)
            names.forEach { assertFalse("${it.layoutInput.text} in $language at $scale", it.hasVisualOverflow || it.isLineEllipsized(0)) }
        }
    }

    /** The entries of the column that are marked, under the remote or not. */
    private fun marked() = compose.onAllNodes(isSelected() and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG))).fetchSemanticsNodes()
        .map { node -> node.config[SemanticsProperties.Text].map { it.text } }

    /** One place at a time looks under the remote; the group it comes back to stays marked. */
    @Test
    fun theGroupIsNoLongerUnderTheRemoteOnceTheMainMenuHasIt() {
        show(isRailOpen = false, LayoutDirection.Ltr, 1f)
        assertEquals(1, compose.onAllNodesWithTag(LIST_CURSOR_TAG).fetchSemanticsNodes().size)
        val group = marked()
        assertEquals(1, group.size)
        show(isRailOpen = true, LayoutDirection.Ltr, 1f)
        compose.onNodeWithTag(LIST_GROUPS_TAG).assertIsDisplayed()
        assertEquals(group, marked())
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

    /** Its lines end between words, or after a hyphen: the number of its channels goes under it where it would leave no room for that. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theWordsOfTheNameUnderTheRemoteStayWhole() {
        for (name in listOf("Saint-Vincent-et-les Grenadines", "Informations internationales", "Le sport du dimanche en famille")) for (scale in listOf(1f, 2f)) {
            val channels = List(1_234) { rank -> Channel("s", "m$rank").let { PlaylistChannel(it, rank + 1, "M", listOf(it), isMissing = true) } }
            val playlist = EffectivePlaylist("p", name, channels)
            show(isRailOpen = false, LayoutDirection.Ltr, scale, listsOf(samples, playlists = listOf(playlist)), playlist.key)
            val text = layoutOf(hasSelectedLine())
            val shown = text.layoutInput.text.text
            assertEquals(name, shown.replace("\u200B", ""))
            assertFalse("$name $scale is cut", text.hasVisualOverflow)
            for (line in 0..<text.lineCount - 1) {
                val end = shown[text.getLineEnd(line) - 1]
                assertTrue("$name $scale: ${shown.substring(text.getLineStart(line), text.getLineEnd(line))}", end == ' ' || end == '\u200B' || end == '-')
            }
        }
    }

    /** The first text of the selected line of the column, that of its name. */
    private fun layoutOf(line: SemanticsMatcher): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and hasAnyAncestor(line), useUnmergedTree = true).fetchSemanticsNodes().first()
        compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
        return results.single()
    }

    private fun hasSelectedLine() = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true) and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG))

    /** What is above it does not move for a longer name. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLineUnderTheRemoteStartsWhereItWouldWithAShortName() {
        for (scale in listOf(1f, 2f)) {
            val tops = listOf("Court", "Le sport du dimanche", "Le sport du dimanche soir en famille", "m".repeat(PlaylistName.MAX_LENGTH)).map { name ->
                val playlists = List(40) { EffectivePlaylist("$it", if (it == 20) name else "Playlist $it", emptyList()) }
                show(isRailOpen = false, LayoutDirection.Ltr, scale, listsOf(samples, playlists = playlists), playlists[20].key)
                compose.onNode(hasSelectedLine(), useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
            }
            assertEquals("$scale", List(tops.size) { tops[0] }, tops)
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

    /** Cut on its line, the name of the channel under the remote is whole over its programmes. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theNameOfTheChannelIsWholeOverItsProgrammes() {
        val name = "France Télévisions Grand Est Alsace Champagne-Ardenne Lorraine HD"
        for (scale in listOf(1f, 2f)) {
            show(isRailOpen = false, LayoutDirection.Ltr, scale, listsOf(listOf(ListedSample(1, name, "FR", null))))
            val results = mutableListOf<TextLayoutResult>()
            val node = compose.onNode(hasText("1 · $name"), useUnmergedTree = true).fetchSemanticsNode()
            compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
            assertFalse("$scale", results.single().let { it.hasVisualOverflow || it.isLineEllipsized(it.lineCount - 1) })
        }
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
        const val BAND = 168f
    }
}
