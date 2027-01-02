package io.github.zimbrel.qorvel.tv.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListScreen
import io.github.zimbrel.qorvel.tv.channels.ChannelListSource
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.NOTHING_CHANGES
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.groups.GROUPS_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.groups.GroupsScreen
import io.github.zimbrel.qorvel.tv.groups.GroupsSource
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.series.SERIES_LIST_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_PLAY_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_SEASONS_TAG
import io.github.zimbrel.qorvel.tv.series.SampleSeries
import io.github.zimbrel.qorvel.tv.series.SeriesHost
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** In the largest texts, what the remote is on is written in full. Fictive names. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class WholeTextsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun show(language: String = "fr", content: @Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage(language) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { QorvelTheme { content() } }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    private fun press(keys: List<Key>) = keys.forEach { key ->
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun nodes(matcher: SemanticsMatcher) = compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()

    private fun assertWhole(nodes: List<SemanticsNode>) {
        assertTrue("nothing to read", nodes.isNotEmpty())
        nodes.forEach { node ->
            val results = mutableListOf<TextLayoutResult>()
            compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
            val text = results.single()
            assertTrue("cut: ${text.layoutInput.text}", !text.hasVisualOverflow && !text.isLineEllipsized(text.lineCount - 1))
        }
    }

    /** Cut at its end alone, on one line: no entry moves as the remote goes through them, and the last one is still on the screen. */
    @Test
    fun theProfileOfTheMainMenu() = theProfileIsOnOneLine(isInBand = false)

    /** There is less room for it beside the list. */
    @Test
    fun theProfileOfTheMainMenuInItsBand() = theProfileIsOnOneLine(isInBand = true)

    private fun theProfileIsOnOneLine(isInBand: Boolean) {
        show { MainRail(RailEntry.TV, "Les petits-enfants du dimanche après-midi", RenderLevel.STANDARD, onOpen = {}, onScreen = {}, onQuit = {}, isInBand = isInBand) }
        fun entries() = nodes(hasContentDescription("sur 6", substring = true)).map { it.boundsInRoot }
        val name = mutableListOf<TextLayoutResult>()
        nodes(hasText("petits-enfants", substring = true)).single().let { compose.runOnUiThread { it.config[SemanticsActions.GetTextLayoutResult].action?.invoke(name) } }
        assertEquals("on one line, its end told by dots", 1 to true, name.single().run { lineCount to isLineEllipsized(0) })
        val before = entries()
        assertEquals(6, before.size)
        assertTrue("${before.last()}", before.last().bottom <= 510f)
        press(listOf(Key.DirectionUp))
        assertEquals(before, entries())
    }

    private fun listSource(programmes: List<ListedProgramme>) = ChannelListSource(
        onAir = { _, _ -> flowOf(OnAir.NOTHING) },
        programmes = { _, _ -> flowOf(programmes) },
        logoUrl = { null },
        logos = { FakeLogoLoader() },
        clock = object : Clock { override fun now() = SAMPLE_TIME },
        renderLevel = flowOf(RenderLevel.STANDARD),
        organizer = NOTHING_CHANGES,
    )

    /** Beside the band of the groups: what a channel that is gone says, then what the keys do on it, in its group and on a channel. */
    private fun whatTheListSays(language: String, removal: String) {
        val gone = Channel("s", "gone")
        val evening = EffectivePlaylist("evening", "Soirée", listOf(PlaylistChannel(gone, 1, "Mosane Télévision Grand Est", listOf(gone), isMissing = true), PlaylistChannel(Channel("s", "1"), 2, "Channel 1", listOf(Channel("s", "1")))))
        show(language) {
            ChannelListScreen(
                listsOf(List(3) { ListedSample(it + 1, "Channel ${it + 1}", "FR", null) }, playlists = listOf(evening)),
                ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, gone, evening.key), listSource(emptyList()),
                onPlay = { _, _ -> }, onClose = {}, inset = LIST_INSET,
            )
        }
        val said = nodes(hasText(removal, substring = true))
        assertWhole(said)
        said.forEach { assertEquals("cut by the end of the column", it.size.height.toFloat(), it.boundsInRoot.height, 0.5f) }
        val help = hasText("OK lang: Menü", substring = true) or hasText("OK lang: menu", substring = true)
        assertWhole(nodes(help))
        press(listOf(Key.DirectionDown))
        assertWhole(nodes(help))
        press(listOf(Key.DirectionLeft))
        assertWhole(nodes(help))
    }

    @Test
    fun whatIsSaidOfAChannelThatIsGoneInGerman() = whatTheListSays("de", "Zum Entfernen: OK lang öffnet das Menü.")

    @Test
    fun whatIsSaidOfAChannelThatIsGoneInDutch() = whatTheListSays("nl", "Om te verwijderen: OK lang opent het menu.")

    @Test
    fun theSelectedProgrammeOfTheList() {
        val start = SAMPLE_TIME - 200.minutes
        val programmes = List(20) { ListedProgramme(start + (it * 30).minutes, start + (it * 30 + 30).minutes, "La Grande Traversée des Alpes à pied, de Nice à Saint-Gingolph, épisode $it") }
        val source = listSource(programmes)
        show {
            ChannelListScreen(
                listsOf(List(3) { ListedSample(it + 1, "Channel ${it + 1}", "FR", null) }), ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, Channel("s", "1"), null), source,
                onPlay = { _, _ -> }, onClose = {}, inset = LIST_INSET,
            )
        }
        val onAir = hasText("épisode 6", substring = true)
        compose.waitUntil(5_000) { nodes(onAir).isNotEmpty() }
        assertWhole(nodes(onAir))
        val shown = nodes(hasText("Grande Traversée", substring = true)).filter { it.layoutInfo.isPlaced }
        assertTrue("${shown.size} programmes", shown.size >= 3)
        shown.forEach { assertEquals("cut by the end of the column", it.size.height.toFloat(), it.boundsInRoot.height, 0.5f) }
    }

    @Test
    fun whatTellsThePlaceOfAGroupInTheSettings() {
        val lists = listsOf(List(3) { ListedSample(it + 1, "Channel ${it + 1}", "FR", "news") })
        val origins = lists.channels.keys.associateWith { ChannelOrigins(PlaceOrigin.CHOSEN_FOR_GROUP, PlaceOrigin.GROUP_OR_NAME) }
        show("de") {
            WithBoundedText { scale ->
                Box { GroupsScreen(lists, GroupsSource({ GroupMode.COUNTRY }, { _, _ -> }, { origins }, { null }), NOTHING_CHANGES, RenderLevel.STANDARD, scale, LIST_INSET, remember { ListNotice() }, onClose = {}) }
            }
        }
        press(listOf(Key.DirectionRight))
        val detail = hasText("Thema:", substring = true) and hasAnyAncestor(hasTestTag(GROUPS_CURSOR_TAG))
        compose.waitUntil(5_000) { nodes(detail).isNotEmpty() }
        assertWhole(nodes(detail))
    }

    @Test
    fun theSeasonsAndTheEpisodesOfASeries() {
        val sample = SampleSeries(MoviePosters({ FakeLogoLoader() }, { null }))
        show { SeriesHost(sample.source(), RenderLevel.STANDARD, remember { MoviesPlace() }, onTop = {}, onPlaying = {}) }
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Drames"), 5_000)
        press(listOf(Key.DirectionCenter))
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Alpha"), 5_000)
        press(listOf(Key.DirectionCenter))
        // On its card, the button that plays comes first where there is an episode to play.
        compose.waitUntilExactlyOneExists(isFocused() and (hasTestTag(SERIES_PLAY_TAG) or hasTestTag(SERIES_LIST_TAG)), 5_000)
        if (nodes(hasTestTag(SERIES_PLAY_TAG)).isNotEmpty()) press(listOf(Key.DirectionDown))
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(SERIES_LIST_TAG), 5_000)
        press(listOf(Key.DirectionCenter))
        compose.waitUntil(5_000) { nodes(hasTestTag(SERIES_SEASONS_TAG)).isNotEmpty() }
        assertWhole(nodes(hasText("Épisodes spéciaux")))
        val episode = hasText("La nuit la plus longue", substring = true)
        assertWhole(nodes(episode))
        val before = nodes(episode).single().boundsInRoot
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        assertEquals("it moves under the remote", before, nodes(episode).single().boundsInRoot)
    }
}
