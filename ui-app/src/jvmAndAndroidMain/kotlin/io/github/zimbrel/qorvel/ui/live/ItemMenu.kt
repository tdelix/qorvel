package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.menu_add_to_group
import io.github.zimbrel.qorvel.resources.menu_also_at
import io.github.zimbrel.qorvel.resources.menu_change_logo
import io.github.zimbrel.qorvel.resources.menu_choose_engine
import io.github.zimbrel.qorvel.resources.menu_delete_group
import io.github.zimbrel.qorvel.resources.menu_hidden_items
import io.github.zimbrel.qorvel.resources.menu_hide_channel
import io.github.zimbrel.qorvel.resources.menu_hide_country
import io.github.zimbrel.qorvel.resources.menu_hide_group
import io.github.zimbrel.qorvel.resources.menu_hide_theme
import io.github.zimbrel.qorvel.resources.menu_move
import io.github.zimbrel.qorvel.resources.menu_new_group
import io.github.zimbrel.qorvel.resources.menu_new_group_with_channel
import io.github.zimbrel.qorvel.resources.menu_open_of
import io.github.zimbrel.qorvel.resources.menu_regroup_variants
import io.github.zimbrel.qorvel.resources.menu_remove_favourite
import io.github.zimbrel.qorvel.resources.menu_remove_from_group
import io.github.zimbrel.qorvel.resources.menu_remove_recent
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.menu_select_many
import io.github.zimbrel.qorvel.resources.menu_separate_variant
import io.github.zimbrel.qorvel.resources.search_programmes
import io.github.zimbrel.qorvel.resources.selection_tick_all
import io.github.zimbrel.qorvel.tv.organize.SameChannel
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.arrows
import io.github.zimbrel.qorvel.ui.providerName
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/** What the menu of a channel or of a group offers. */
sealed interface ItemEntry

/**
 * [NEW_GROUP] is empty from the menu of a group, with the channel from its own; [RENAME] is of a channel, or of a group that has a name of its
 * own; [CHANGE_LOGO] of a channel; [DELETE_GROUP] of one of the viewer. [SELECT] ticks the channel, or the group itself, and [TICK_ALL] the channels of the group, for more to be done to them at once.
 * [CHOOSE_ENGINE] asks what is to read the channel, that one alone, and [SEPARATE_VARIANT] which of its qualities gets a line of its own; [REGROUP_VARIANTS] puts one back.
 */
enum class ItemAction : ItemEntry {
    PROGRAMMES, ADD_FAVOURITE, REMOVE_FAVOURITE, REMOVE_FROM_RECENT, REMOVE_FROM_GROUP, NEW_GROUP, RENAME, CHANGE_LOGO, CHOOSE_ENGINE, MOVE, SEPARATE_VARIANT, REGROUP_VARIANTS, SELECT, TICK_ALL, DELETE_GROUP,
    HIDE_CHANNEL, HIDE_GROUP, HIDE_COUNTRY, HIDE_THEME, HIDDEN_ITEMS,
}

/** Adds the channel to [group], one of the viewer's that does not have it. */
data class AddToGroup(val group: LiveGroup) : ItemEntry

/** Asks whether the channel is the one of [sources], or to separate it from theirs. */
data class AlsoAt(val sources: String, val same: SameChannel) : ItemEntry

/** What a menu is of: [channel] in [group], or the group itself when it is null. [at] is where in the window a mouse asked for it. */
data class ItemMenu(val group: LiveGroup, val channel: LiveChannel? = null, val at: Offset? = null)

/**
 * What the menu offers in the list [groups] of [ranking], where [hidden] is hidden already: the entries of the TV for one channel or one
 * group; [hasEngines] where another engine can read a channel. The favourites and the channels watched last are made by the app, and are not hidden; nor is a group of the viewer. [same] is what several
 * sources have in common: it may be known only once the menu is open, and what tells of it comes last, for nothing to move under the finger.
 */
fun ItemMenu.actions(groups: List<LiveGroup>, ranking: ListGrouping, hidden: Set<ListItem>, hasEngines: Boolean = false, same: SameList? = null): List<ItemEntry> = buildList {
    val container = OrderContainer.decode(group.key)
    val isDetected = !group.isComposed && container !is PersonalGroup
    if (channel != null) {
        if (group.isRecent) add(ItemAction.REMOVE_FROM_RECENT)
        add(ItemAction.PROGRAMMES)
        val isFavourite = groups.any { it.key == OrderContainer.Favourites.encode() && it.channels.any { line -> line.channel == channel.channel } }
        add(if (isFavourite) ItemAction.REMOVE_FAVOURITE else ItemAction.ADD_FAVOURITE)
        groups.forEach { if (it.isTheViewers() && it.channels.none { line -> line.channel == channel.channel }) add(AddToGroup(it)) }
        if (group.isTheViewers()) add(ItemAction.REMOVE_FROM_GROUP)
        add(ItemAction.NEW_GROUP)
        add(ItemAction.RENAME)
        add(ItemAction.CHANGE_LOGO)
        if (hasEngines) add(ItemAction.CHOOSE_ENGINE)
        if (group.isOrdered && group.channels.size > 1) add(ItemAction.MOVE)
        if (channel.line?.variants.orEmpty().size > 1) add(ItemAction.SEPARATE_VARIANT)
        if (channel.line?.isAlone == true) add(ItemAction.REGROUP_VARIANTS)
        add(ItemAction.SELECT)
        add(ItemAction.HIDE_CHANNEL)
    } else {
        if (group.channels.isNotEmpty()) add(ItemAction.TICK_ALL)
        // A country or a theme has no name of its own to change.
        if (container is PersonalGroup || container is ProviderGroup) add(ItemAction.RENAME)
        if (groups.any { it.key != group.key && it.goesWith(group) }) add(ItemAction.MOVE)
        if (container is PersonalGroup) add(ItemAction.DELETE_GROUP)
        add(ItemAction.NEW_GROUP)
        // Nothing is ticked among the favourites, nor the channels watched last.
        if (!group.isComposed) add(ItemAction.SELECT)
    }
    if (isDetected) add(ItemAction.HIDE_GROUP)
    channel?.place?.let { (country, theme) ->
        // In the ranking by it, the group is the country, or the theme. One hidden already still has its channels in the groups of the viewer.
        if (ranking != ListGrouping.COUNTRY && Country(country) !in hidden) add(ItemAction.HIDE_COUNTRY)
        if (ranking != ListGrouping.THEME && Theme(theme) !in hidden) add(ItemAction.HIDE_THEME)
    }
    add(ItemAction.HIDDEN_ITEMS)
    if (channel != null && same != null) same.of(channel.channel)?.let { its -> same.othersOf(channel.channel)?.let { add(AlsoAt(it, its)) } }
}

private fun LiveGroup.isTheViewers(): Boolean = OrderContainer.decode(key) is PersonalGroup

@Composable
internal fun ItemMenuSheet(menu: ItemMenu, actions: List<ItemEntry>, onChoose: (ItemEntry) -> Unit, onClose: () -> Unit) =
    MenuOver(menu.at, onClose) { modifier, shape -> ItemMenuPanel(menu, actions, onChoose, modifier, shape) }

/** [panel] where a mouse asked for it, [at], or else as a [MenuSheet]: in the shape it has there. */
@Composable
internal fun MenuOver(at: Offset?, onClose: () -> Unit, panel: @Composable (Modifier, Shape) -> Unit) =
    if (at == null) MenuSheet(onClose) { panel(it, SHEET_SHAPE) } else MenuAt(at, onClose) { panel(it, RoundedCornerShape(12.dp)) }

/** [panel] with its corner at [at], brought back in the window where it would leave it, and as high as the window at most. */
@Composable
internal fun MenuAt(at: Offset, onClose: () -> Unit, panel: @Composable (Modifier) -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        val still = remember { MutableInteractionSource() }
        Layout(
            { panel(Modifier.clickable(still, indication = null) {}) },
            Modifier.fillMaxSize().pointerInput(onClose) { closedByAnyPress(onClose) },
        ) { panels, constraints ->
            val menu = panels.single().measure(Constraints(maxWidth = minOf(POINTED_WIDTH.roundToPx(), constraints.maxWidth), maxHeight = constraints.maxHeight))
            layout(constraints.maxWidth, constraints.maxHeight) {
                menu.place(at.x.roundToInt().coerceIn(0, constraints.maxWidth - menu.width), at.y.roundToInt().coerceIn(0, constraints.maxHeight - menu.height))
            }
        }
    }
}

/** With either button of the mouse, where nothing of the menu took it. */
private suspend fun PointerInputScope.closedByAnyPress(onClose: () -> Unit) = awaitPointerEventScope {
    while (true) {
        val event = awaitPointerEvent()
        if (event.type == PointerEventType.Press && event.changes.none { it.isConsumed }) onClose()
    }
}

private val POINTED_WIDTH = 360.dp

/** [panel] over the whole window, at its bottom, where a thumb is: a touch beside it closes it, as Back does. */
@Composable
internal fun MenuSheet(onClose: () -> Unit, panel: @Composable (Modifier) -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        val still = remember { MutableInteractionSource() }
        Box(Modifier.fillMaxSize().clickable(still, indication = null, onClick = onClose), contentAlignment = Alignment.BottomCenter) {
            // A touch between two entries is not one beside the menu.
            panel(Modifier.navigationBarsPadding().clickable(still, indication = null) {})
        }
    }
}

@Composable
internal fun ItemMenuPanel(menu: ItemMenu, actions: List<ItemEntry>, onChoose: (ItemEntry) -> Unit, modifier: Modifier = Modifier, shape: Shape = SHEET_SHAPE) =
    MenuPanel(menu.title(), actions.map { action -> menu.label(action) to { onChoose(action) } }, modifier, shape)

private val SHEET_SHAPE = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)

/** What can be chosen, each by its words, under [title], with what more [about] has to say of the one of an index. Opened by the keys, they are on its first entry. */
@Composable
internal fun MenuPanel(title: String, entries: List<Pair<String, () -> Unit>>, modifier: Modifier = Modifier, shape: Shape = SHEET_SHAPE, about: (Int) -> String? = { null }) {
    val first = remember { FocusRequester() }
    Column(
        modifier.keysFrom(first.takeIf { entries.isNotEmpty() }).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, shape)
            .verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
    ) {
        BasicText(
            title, style = text(17, CadranColors.Text, FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
        )
        entries.forEachIndexed { index, (label, onChoose) ->
            Box(
                (if (index == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onChoose).padding(horizontal = 20.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Column {
                    BasicText(label, style = text(16, CadranColors.Text))
                    about(index)?.let { BasicText(it, style = text(13, CadranColors.TextSecondary)) }
                }
            }
        }
    }
}

/** The arrows go from line to line of this panel; one opened by the keys is on [first], null where it has no line. */
@Composable
internal fun Modifier.keysFrom(first: FocusRequester?): Modifier {
    val aim = LocalKeyAim.current
    LaunchedEffect(Unit) { if (aim.isOn) first?.requestFocus() }
    return arrows(LocalFocusManager.current)
}

@Composable
private fun ItemMenu.title(): String = channel?.name ?: group.title()

/** What [action] does, in the words of the viewer. */
@Composable
private fun ItemMenu.label(action: ItemEntry): String = when (action) {
    is AddToGroup -> stringResource(Res.string.menu_add_to_group, providerName(action.group.title()))
    is AlsoAt -> stringResource(Res.string.menu_also_at, action.sources)
    ItemAction.REMOVE_FROM_RECENT -> stringResource(Res.string.menu_remove_recent)
    ItemAction.REMOVE_FROM_GROUP -> stringResource(Res.string.menu_remove_from_group)
    ItemAction.NEW_GROUP -> stringResource(if (channel == null) Res.string.menu_new_group else Res.string.menu_new_group_with_channel)
    ItemAction.RENAME -> stringResource(Res.string.menu_rename)
    ItemAction.CHANGE_LOGO -> stringResource(Res.string.menu_change_logo)
    ItemAction.CHOOSE_ENGINE -> stringResource(Res.string.menu_choose_engine)
    ItemAction.MOVE -> stringResource(Res.string.menu_move)
    ItemAction.SEPARATE_VARIANT -> stringResource(Res.string.menu_separate_variant)
    ItemAction.REGROUP_VARIANTS -> stringResource(Res.string.menu_regroup_variants)
    ItemAction.SELECT -> stringResource(Res.string.menu_select_many)
    ItemAction.TICK_ALL -> stringResource(Res.string.selection_tick_all)
    ItemAction.DELETE_GROUP -> stringResource(Res.string.menu_delete_group, providerName(group.title()))
    ItemAction.PROGRAMMES -> stringResource(Res.string.search_programmes)
    ItemAction.ADD_FAVOURITE -> stringResource(Res.string.menu_add_favourite)
    ItemAction.REMOVE_FAVOURITE -> stringResource(Res.string.menu_remove_favourite)
    ItemAction.HIDE_CHANNEL -> stringResource(Res.string.menu_hide_channel, providerName(channel?.name.orEmpty()))
    ItemAction.HIDE_GROUP -> when (val container = OrderContainer.decode(group.key)) {
        is Country -> stringResource(Res.string.menu_hide_country, countryTitle(container.code))
        is Theme -> stringResource(Res.string.menu_hide_theme, groupTitle(container, name = null))
        else -> stringResource(Res.string.menu_hide_group, providerName(group.title()))
    }
    ItemAction.HIDE_COUNTRY -> stringResource(Res.string.menu_hide_country, countryTitle(channel?.place?.country))
    ItemAction.HIDE_THEME -> stringResource(Res.string.menu_hide_theme, groupTitle(Theme(channel?.place?.theme), name = null))
    ItemAction.HIDDEN_ITEMS -> stringResource(Res.string.menu_hidden_items)
}

/** What the menu of [name] is called for the screen reader. */
@Composable
internal fun menuLabel(name: String): String = stringResource(Res.string.menu_open_of, providerName(name))

/** The button that opens a menu, called [label]: a long press is never the only way to it. */
@Composable
internal fun MenuButton(label: String, onOpen: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = onOpen).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { SignImage(Sign.MORE, CadranColors.TextSecondary, 22.sp) }
}

/** A touch does [onClick]; a long press, which [menuLabel] names, the right button of a mouse, or the key of the menus, opens the menu, when there is one. [clickLabel] names what the touch does, where the line does not. */
internal fun Modifier.touched(onMenu: (() -> Unit)?, menuLabel: String? = null, clickLabel: String? = null, onClick: () -> Unit): Modifier =
    if (onMenu == null) clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
    else pointerInput(onMenu) {
        awaitPointerEventScope {
            while (true) {
                // Before the touch under it hears of it.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    onMenu()
                }
            }
        }
    }.onKeyEvent { event ->
        val isAsked = event.key == Key.Menu || (event.key == Key.F10 && event.isShiftPressed)
        if (isAsked && event.type == KeyEventType.KeyDown) onMenu()
        isAsked
    }.combinedClickable(onClickLabel = clickLabel, role = Role.Button, onLongClickLabel = menuLabel, onLongClick = onMenu, onClick = onClick)
