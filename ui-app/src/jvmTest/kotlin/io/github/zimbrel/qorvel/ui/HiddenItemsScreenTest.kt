package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.hidden_items_show_action
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.menu_select_many
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.selection_continue
import io.github.zimbrel.qorvel.resources.selection_end
import io.github.zimbrel.qorvel.resources.selection_leave
import io.github.zimbrel.qorvel.resources.selection_leave_title
import io.github.zimbrel.qorvel.resources.selection_none
import io.github.zimbrel.qorvel.resources.selection_tick_all_items
import io.github.zimbrel.qorvel.resources.settings_section_people
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** What the profile hid, shown again one by one or several at once. Fictive names only. */
@OptIn(ExperimentalComposeUiApi::class)
class HiddenItemsScreenTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val alpha = HiddenItem(Channel("s", "1"), "Alpha")
    private val mike = HiddenItem(Channel("s", "2"), "Mike", isGone = true)
    private val zulu = HiddenItem(Channel("s", "3"), "Zulu")
    private val hidden = MutableStateFlow(listOf(alpha, mike, zulu))
    private val written = mutableListOf<OrganizeGesture<Channel>>()
    private var end: GestureEnd = GestureEnd.Done
    private val edits = ListEdits(scope) { gesture ->
        written += gesture
        if (end == GestureEnd.Done && gesture is OrganizeGesture.ShowAll) hidden.value = hidden.value.filter { it.item !in gesture.items }
        CompletableDeferred(end)
    }
    private val editing = ListEditing(hidden, edits)
    private var isRead by mutableStateOf(true)
    private val ticks = mutableStateOf<Set<ListItem>?>(null)
    private var isKept by mutableStateOf(true)
    private val steps = BackSteps()
    private val scene by lazy {
        ImageComposeScene(400, 700, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalBackSteps provides steps) { HiddenItems(hidden.collectAsState().value.takeIf { isRead }, editing, onClose = {}, held = ticks.takeIf { isKept }) } }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() {
        scene.close()
        scope.cancel()
    }

    private fun Hands.line(name: String) = nodes().first { name in it.says() }
    private fun Hands.touchLine(name: String) = touch(line(name).says())
    private fun Hands.ticked() = nodes().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On }.map { it.says() }
    private fun Hands.showButton() = nodes().last { it.says() == said(Res.string.hidden_items_show_action) }
    private fun Hands.isOffered() = SemanticsProperties.Disabled !in showButton().config

    @Test
    fun aTouchShowsOneAgainUntilTheyAreTicked() = hands.run {
        until("Alpha")
        touchLine("Alpha")
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.Show(alpha.item)), written.toList())
        touch(Res.string.menu_select_many)
        until(Res.string.selection_none)
        assertFalse(isOffered())
        touchLine("Zulu")
        assertEquals(1, written.size, "it is ticked alone")
        assertTrue(ticked().single().contains("Zulu") && isOffered())
        touch(Res.string.selection_end)
        until(Res.string.hidden_items_title)
        assertEquals(emptyList(), ticked())
    }

    @Test
    fun severalAreShownAgainOnceItIsConfirmedAndTheTicksAreOver() = hands.run {
        until("Alpha")
        checkNotNull(line("Alpha").config[SemanticsActions.OnLongClick].action)()
        frames()
        assertTrue(ticked().single().contains("Alpha"))
        touchLine("Mike")
        checkNotNull(showButton().config[SemanticsActions.OnClick].action)()
        until(Res.string.ask_cancel)
        assertEquals(emptyList(), written.toList())
        touch(Res.string.ask_cancel)
        assertEquals(2, ticked().size)
        checkNotNull(showButton().config[SemanticsActions.OnClick].action)()
        until(Res.string.ask_cancel)
        checkNotNull(nodes().last { it.says() == said(Res.string.hidden_items_show_action) }.config[SemanticsActions.OnClick].action)()
        frames()
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.ShowAll(setOf<ListItem>(alpha.item, mike.item))), written.toList())
        until(Res.string.hidden_items_title)
        assertFalse(shows("Alpha"))
    }

    /** One alone is not asked about, and what is not done stays ticked. */
    @Test
    fun whatCouldNotBeDoneStaysTicked() = hands.run {
        end = GestureEnd.Failed
        until("Alpha")
        touch(Res.string.menu_select_many)
        touchLine("Zulu")
        checkNotNull(showButton().config[SemanticsActions.OnClick].action)()
        until(Res.string.organize_failed)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.ShowAll(setOf<ListItem>(zulu.item))), written.toList())
        assertEquals(1, ticked().size)
    }

    @Test
    fun allAreTickedAtOnceAndBackEndsTheTicksFirst() = hands.run {
        until("Alpha")
        touch(Res.string.menu_select_many)
        assertTrue(steps.isOpen)
        touch(Res.string.selection_tick_all_items)
        assertEquals(4, ticked().size, "the three of them and the line that ticks them all")
        touch(Res.string.selection_tick_all_items)
        assertEquals(emptyList(), ticked())
        assertTrue(steps.back())
        until(Res.string.hidden_items_title)
        assertFalse(steps.isOpen)
    }

    /** With either way out, Back or the cross; one ticked alone is given up at once. */
    @Test
    fun severalTickedAreGivenUpOnceThatIsConfirmed() = hands.run {
        until("Alpha")
        touch(Res.string.menu_select_many)
        touchLine("Alpha")
        touchLine("Zulu")
        assertTrue(steps.back())
        until(Res.string.selection_leave_title)
        touch(Res.string.selection_continue)
        assertFalse(shows(Res.string.selection_leave_title))
        assertEquals(2, ticked().size)
        touch(Res.string.selection_end)
        until(Res.string.selection_leave_title)
        touch(Res.string.selection_leave)
        until(Res.string.hidden_items_title)
        assertEquals(emptyList(), written.toList())
        touch(Res.string.menu_select_many)
        touchLine("Mike")
        touch(Res.string.selection_end)
        until(Res.string.hidden_items_title)
    }

    /** By another entry of the menu, or another section of the settings: both go through the same steps. */
    @Test
    fun anotherScreenIsGoneToOnceSeveralTicksAreGivenUp() = hands.run {
        isKept = false
        var gone = 0
        until("Alpha")
        touch(Res.string.menu_select_many)
        touchLine("Alpha")
        touchLine("Zulu")
        steps.leave { gone++ }
        until(Res.string.selection_leave_title)
        assertEquals(0, gone)
        touch(Res.string.selection_continue)
        assertEquals(2 to 0, ticked().size to gone)
        steps.leave { gone++ }
        until(Res.string.selection_leave_title)
        touch(Res.string.selection_continue)
        // Asked for by the cross, it leads nowhere else.
        touch(Res.string.selection_end)
        until(Res.string.selection_leave_title)
        touch(Res.string.selection_leave)
        until(Res.string.hidden_items_title)
        assertEquals(0, gone)
        touch(Res.string.menu_select_many)
        touchLine("Alpha")
        touchLine("Zulu")
        steps.leave { gone++ }
        until(Res.string.selection_leave_title)
        touch(Res.string.selection_leave)
        assertEquals(1, gone)
        steps.leave { gone++ }
        assertEquals(2, gone, "nothing is ticked any more")
    }

    /** Those of the list of the channels are there still once it is come back to. */
    @Test
    fun whatIsKeptAroundIsNotAskedAbout() = hands.run {
        var gone = 0
        until("Alpha")
        ticks.value = setOf(alpha.item, zulu.item)
        frames()
        steps.leave { gone++ }
        assertEquals(1, gone)
        assertEquals(2, ticked().size)
    }

    @Test
    fun anotherSectionOfTheSettingsAsksFirst() {
        val support = TestAppData()
        val settings = ImageComposeScene(1200, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalBackSteps provides steps) { AppRootAt(support.data, Modifier, AppPage.HIDDEN, editing, offersProfiles = true) } }
        }
        try {
            Hands(loop) { settings }.run {
                until("Alpha")
                touch(Res.string.menu_select_many)
                touchLine("Alpha")
                touchLine("Zulu")
                val people = nodes().first { SemanticsActions.OnClick in it.config && it.says().startsWith(said(Res.string.settings_section_people)) }
                fun toThePeople() = checkNotNull(people.config[SemanticsActions.OnClick].action)().also { frames() }
                toThePeople()
                until(Res.string.selection_leave_title)
                touch(Res.string.selection_continue)
                assertEquals(2, ticked().size)
                toThePeople()
                until(Res.string.selection_leave_title)
                touch(Res.string.selection_leave)
                assertFalse(shows("Alpha"))
            }
        } finally {
            settings.close()
            support.close()
        }
    }

    /** The screen made again, as the phone is turned: they are read after it. */
    @Test
    fun whatIsTickedIsStillThereOnceTheyAreRead() = hands.run {
        isRead = false
        ticks.value = setOf(alpha.item, zulu.item)
        frames(10)
        isRead = true
        until("Alpha")
        assertEquals(2, ticked().size)
    }

    /** Shown again from another device meanwhile. */
    @Test
    fun theTicksAreOverWhenNothingOfThemIsHiddenAnyMore() = hands.run {
        hidden.value = listOf(alpha, mike, HiddenItem(Country("BE")))
        until("Alpha")
        touch(Res.string.menu_select_many)
        touchLine("Alpha")
        hidden.value = hidden.value - alpha
        until(Res.string.hidden_items_title)
    }
}
