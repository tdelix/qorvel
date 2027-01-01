package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_recent
import io.github.zimbrel.qorvel.resources.menu_open_of
import io.github.zimbrel.qorvel.resources.menu_remove_recent
import io.github.zimbrel.qorvel.resources.organize_recent_removed
import io.github.zimbrel.qorvel.resources.organize_undo_action
import io.github.zimbrel.qorvel.resources.selection_add_to_group
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TestRule

/** The channels watched last: one order for all the screens, their group in the list, and the way out of it. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecentOrderOfTheListTest {
    private val a = Channel("s", "a")
    private val b = Channel("s", "b")
    private val c = Channel("s", "c")
    private val latest = MutableStateFlow(listOf(b, a))
    private val removed = MutableStateFlow(emptySet<Channel>())
    private val recent = RecentlyWatched({ if (it == "p") latest else flowOf(listOf(c)) }, { if (it == "p") removed else flowOf(emptySet()) })

    @Test
    fun nothingMovesUnderTheFingerUntilTheListOrTheGuideOpens() = runTest(UnconfinedTestDispatcher()) {
        val list = mutableListOf<List<Channel>>()
        val zap = mutableListOf<List<Channel>>()
        backgroundScope.launch { recent.follow("p").toList(list) }
        backgroundScope.launch { recent.follow("p").toList(zap) }
        latest.value = listOf(c, b, a)
        assertEquals(listOf(listOf(b, a)), list)
        assertEquals(listOf(b, a), recent.follow("p").first(), "nor for a screen that comes after")
        recent.readAgain()
        assertEquals(listOf(listOf(b, a), listOf(c, b, a)), list)
        assertEquals(list, zap, "the zap goes round them in the order of the list")
        assertEquals(listOf(c), recent.follow("another").first())
    }

    @Test
    fun theFirstOneWatchedShowsByItselfAndTheOrderIsKeptFromThenOn() = runTest(UnconfinedTestDispatcher()) {
        latest.value = emptyList()
        val list = mutableListOf<List<Channel>>()
        val zap = mutableListOf<List<Channel>>()
        backgroundScope.launch { recent.follow("p").toList(list) }
        backgroundScope.launch { recent.follow("p").toList(zap) }
        latest.value = listOf(a)
        latest.value = listOf(b, a)
        assertEquals(listOf(emptyList(), listOf(a)), list)
        assertEquals(list, zap)
        removed.value = setOf(a)
        assertEquals(emptyList(), list.last())
        latest.value = listOf(c, b, a)
        assertEquals(emptyList(), list.last(), "what was taken out comes back where it was")
        recent.readAgain()
        assertEquals(listOf(c, b), list.last())
    }

    @Test
    fun oneTakenOutLeavesAtOnceAndTheHistoryClearedLeavesNone() = runTest(UnconfinedTestDispatcher()) {
        val list = mutableListOf<List<Channel>>()
        backgroundScope.launch { recent.follow("p").toList(list) }
        removed.value = setOf(b)
        assertEquals(listOf(a), list.last())
        removed.value = emptySet()
        assertEquals(listOf(b, a), list.last(), "taken back, it is where it was")
        latest.value = emptyList()
        assertEquals(emptyList(), list.last())
    }
}

/** The group of the channels watched last under a finger. */
@OptIn(ExperimentalComposeUiApi::class)
class RecentGroupTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private fun line(key: Int) = LiveChannel(Channel("s", "$key"), "Channel $key")
    private val recent = LiveGroup(OrderContainer.Recent.encode(), null, listOf(line(3), line(1)))
    private val france = LiveGroup(Country("FR").encode(), null, List(4) { line(it) })
    private val groups = MutableStateFlow(listOf(recent, france))
    private var asked = 0
    private val source = ChannelListSource({ groups }, { flowOf(null) }, { flowOf(emptyList()) }, onRecent = { asked++ })
    private val written = mutableListOf<OrganizeGesture<Channel>>()
    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { written += it; CompletableDeferred(GestureEnd.Done) })
    private val held = HeldChannelList(ChannelListState(ranking = ListGrouping.COUNTRY))
    private var current: Channel? = null
    private val scene by lazy {
        ImageComposeScene(400, 800, density = Density(1f), coroutineContext = loop) { UiAppTheme { ChannelListScreen(source, current, {}, { _, _ -> }, editing, held = held) } }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() {
        scene.close()
        scope.cancel()
    }

    @Test
    fun theListOpensOnTheGroupOfWhatPlaysAndNotOnThem() = hands.run {
        current = Channel("s", "3")
        until("Channel 3")
        assertEquals(france.key, held.state.open)
        assertEquals(0, asked)
    }

    @Test
    fun theirOrderIsThatOfNowEachTimeTheirGroupIsOpened() = hands.run {
        until(Res.string.list_recent)
        touch(Res.string.list_recent)
        assertEquals(recent.key to 1, held.state.open to asked)
        touch(Res.string.list_recent)
        assertEquals(null to 1, held.state.open to asked, "closed, it is not read")
    }

    @Test
    fun oneIsTakenOutFromItsMenuAndThatIsTakenBack() = hands.run {
        held.state = held.state.copy(open = recent.key)
        until("Channel 3")
        touch(Res.string.menu_open_of, providerName("Channel 3"))
        touch(Res.string.menu_remove_recent)
        val gesture = OrganizeGesture.RemoveFromRecent(setOf(Channel("s", "3")))
        assertEquals(listOf<OrganizeGesture<Channel>>(gesture), written.toList())
        until(Res.string.organize_recent_removed, providerName("Channel 3"))
        touch(Res.string.organize_undo_action)
        assertEquals(OrganizeGesture.Undo(gesture), written.last())
    }

    @Test
    fun severalAreTakenOutTogether() = hands.run {
        held.state = held.state.copy(open = recent.key)
        held.selection = ListSelection(setOf(Channel("s", "3"), Channel("s", "1")))
        until("Channel 3")
        touch(Res.string.selection_add_to_group)
        touch(Res.string.menu_remove_recent)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.RemoveFromRecent(setOf(Channel("s", "3"), Channel("s", "1")))), written.toList())
        until("2")
    }
}
