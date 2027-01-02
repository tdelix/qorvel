package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.groups_mode_provider
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_preparing
import io.github.zimbrel.qorvel.resources.list_rank_country
import io.github.zimbrel.qorvel.resources.list_rank_country_theme
import io.github.zimbrel.qorvel.resources.list_rank_theme
import io.github.zimbrel.qorvel.resources.list_ranked_by
import io.github.zimbrel.qorvel.resources.list_ranked_by_said
import io.github.zimbrel.qorvel.resources.settings_ranking_about
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.StringResource
import org.junit.Rule
import org.junit.rules.TestRule

/** The line that tells how the channels are grouped, and its menu, under a finger on a phone. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class RankingMenuTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val rows = List(30) { LiveChannel(Channel("s", "$it"), "Channel $it", it) }

    /** Each ranking has a group of its own name. */
    private val lists = ListGrouping.entries.associateWith { MutableStateFlow<List<LiveGroup>?>(listOf(LiveGroup("g-$it", "Group by $it", rows))) }
    private val source = ChannelListSource({ lists.getValue(it) }, { flowOf(null) }, { flowOf(emptyList()) })
    private val editing = ListEditing(flowOf(listOf(HiddenItem(Channel("s", "99"), "Hidden"))), ListEdits(scope) { CompletableDeferred(GestureEnd.Done) })
    private val held = HeldChannelList()
    private val watched = mutableListOf<Channel>()
    private var width = 360
    private var fontScale = 1f
    private val scene by lazy {
        ImageComposeScene(width, 640, density = Density(1f, fontScale), coroutineContext = loop) { UiAppTheme { ChannelListScreen(source, null, { watched += it }, { _, _ -> }, editing, held = held) } }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() {
        scene.close()
        scope.cancel()
    }

    private fun named(ranking: StringResource) = hands.said(Res.string.list_ranked_by_said, hands.said(ranking))

    private fun line(ranking: StringResource) = with(hands) { nodes().single { it.says() == named(ranking) } }

    private val isInSight get() = held.scroll.layoutInfo.visibleItemsInfo.any { it.key == "ranking" }

    @Test
    fun itsMenuOffersTheFourRankingsAndAppliesTheOneTouched() = hands.run {
        until("Group by COUNTRY")
        touch("Group by COUNTRY")
        assertEquals("g-COUNTRY", held.state.open)
        touch(named(Res.string.list_rank_country))
        until(Res.string.settings_ranking_about)
        val all = listOf(Res.string.list_rank_country, Res.string.list_rank_theme, Res.string.list_rank_country_theme, Res.string.groups_mode_provider).map { said(it) }
        val choices = nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) != null }
        assertEquals(all, choices.map { it.says() })
        assertEquals(listOf(all.first()), choices.filter { it.config[SemanticsProperties.Selected] }.map { it.says() })
        touch(Res.string.list_rank_theme)
        until("Group by THEME")
        assertEquals(ListGrouping.THEME, held.state.ranking)
        assertNull(held.state.open, "none of the other groups is open")
        assertFalse(shows(Res.string.settings_ranking_about), "the menu is gone")
        assertTrue(shows(named(Res.string.list_rank_theme)))
        assertEquals(emptyList(), watched.toList())
    }

    @Test
    fun theRankingInUseChosenAgainChangesNothing() = hands.run {
        until("Group by COUNTRY")
        touch("Group by COUNTRY")
        touch(named(Res.string.list_rank_country))
        touch(Res.string.list_rank_country)
        assertFalse(shows(Res.string.settings_ranking_about))
        assertEquals("g-COUNTRY", held.state.open, "its group stays open")
    }

    @Test
    fun itGoesUpWithTheList() = hands.run {
        held.state = held.state.toggled("g-COUNTRY")
        until("Channel 0")
        assertTrue(isInSight)
        held.scroll.dispatchRawDelta(400f)
        frames()
        assertFalse(isInSight)
    }

    /** Nothing in a ranking, or not yet: another one is a touch away, above what is said. */
    @Test
    fun itStaysAboveWhatTakesThePlaceOfTheList() = hands.run {
        fun topOf(what: StringResource) = nodes().first { it.says() == said(what) }.boundsInRoot.top
        for ((groups, message) in listOf(null to Res.string.list_preparing, emptyList<LiveGroup>() to Res.string.list_empty)) {
            lists.getValue(ListGrouping.COUNTRY).value = groups
            until(message)
            assertEquals(0f, line(Res.string.list_rank_country).boundsInRoot.top)
            assertTrue(topOf(message) >= 48f)
        }
        assertTrue(shows(Res.string.hidden_items_title))
        touch(named(Res.string.list_rank_country))
        touch(Res.string.groups_mode_provider)
        until("Group by PROVIDER")
        assertTrue(isInSight)
    }

    /** Opened over a list that is being read: what comes under it takes nothing away. */
    @Test
    fun theMenuStaysAsTheListComes() = hands.run {
        lists.getValue(ListGrouping.COUNTRY).value = null
        until(Res.string.list_preparing)
        touch(named(Res.string.list_rank_country))
        until(Res.string.settings_ranking_about)
        lists.getValue(ListGrouping.COUNTRY).value = listOf(LiveGroup("g", "It came", rows))
        until("It came")
        assertTrue(shows(Res.string.settings_ranking_about))
    }

    @Test
    fun itIsBackAtTheTopOnceChannelsAreNoLongerTickedNorMoved() = hands.run {
        held.state = held.state.toggled("g-COUNTRY")
        until("Channel 0")
        held.selection = ListSelection(setOf(Channel("s", "1")))
        frames(20)
        assertFalse(shows(named(Res.string.list_rank_country)), "a bar has its place")
        held.move = ListMove.of(lists.getValue(ListGrouping.COUNTRY).value!!.single(), setOf(Channel("s", "1")))
        frames(20)
        held.endArranging()
        frames(20)
        assertTrue(isInSight)
        assertEquals(0f, line(Res.string.list_rank_country).boundsInRoot.top)
    }

    /** Further down, the list stays where it was. */
    @Test
    fun theListThatWasScrolledDoesNotMoveAsTheLineComesBack() = hands.run {
        held.state = held.state.toggled("g-COUNTRY")
        until("Channel 0")
        held.selection = ListSelection(setOf(Channel("s", "1")))
        frames(20)
        held.scroll.dispatchRawDelta(500f)
        frames()
        val before = held.scroll.layoutInfo.visibleItemsInfo.first().key
        held.endArranging()
        frames(20)
        assertEquals(before, held.scroll.layoutInfo.visibleItemsInfo.first().key)
    }

    private fun words(ranking: StringResource) = line(ranking).config[SemanticsProperties.Text].joinToString { it.text }

    @Test
    fun itTellsWhatItDoesWhereThereIsRoom() = hands.run {
        held.state = held.state.ranked(ListGrouping.COUNTRY_THEME)
        until("Group by COUNTRY_THEME")
        assertEquals(said(Res.string.list_ranked_by, said(Res.string.list_rank_country_theme)), words(Res.string.list_rank_country_theme))
    }

    @Test
    fun itKeepsToOneLineInTheLargestTexts() = hands.run {
        width = 320
        fontScale = 2f
        held.state = held.state.ranked(ListGrouping.COUNTRY_THEME)
        until("Group by COUNTRY_THEME")
        assertEquals(said(Res.string.list_rank_country_theme), words(Res.string.list_rank_country_theme))
        assertTrue(line(Res.string.list_rank_country_theme).boundsInRoot.height in 48f..56f)
    }
}
