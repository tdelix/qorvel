package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.hidden_items_show_action
import io.github.zimbrel.qorvel.resources.hidden_items_show_question
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.menu_add_to_playlist
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.resources.menu_remove_favourite
import io.github.zimbrel.qorvel.resources.menu_remove_recent
import io.github.zimbrel.qorvel.resources.selection_add_to_group
import io.github.zimbrel.qorvel.resources.selection_both_ticked
import io.github.zimbrel.qorvel.resources.selection_channels
import io.github.zimbrel.qorvel.resources.selection_channels_ticked
import io.github.zimbrel.qorvel.resources.selection_continue
import io.github.zimbrel.qorvel.resources.selection_end
import io.github.zimbrel.qorvel.resources.selection_groups
import io.github.zimbrel.qorvel.resources.selection_groups_ticked
import io.github.zimbrel.qorvel.resources.selection_hide
import io.github.zimbrel.qorvel.resources.selection_hold_ok
import io.github.zimbrel.qorvel.resources.selection_items_ticked
import io.github.zimbrel.qorvel.resources.selection_leave
import io.github.zimbrel.qorvel.resources.selection_leave_title
import io.github.zimbrel.qorvel.resources.selection_move
import io.github.zimbrel.qorvel.resources.selection_no_common_action
import io.github.zimbrel.qorvel.resources.selection_new_group
import io.github.zimbrel.qorvel.resources.selection_none
import io.github.zimbrel.qorvel.resources.selection_remove_from_group
import io.github.zimbrel.qorvel.resources.selection_tick_all
import io.github.zimbrel.qorvel.resources.selection_tick_all_items
import io.github.zimbrel.qorvel.resources.selection_untick_all
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The panel of the actions over the list, named after what is ticked. */
@Composable
internal fun SelectionActionsPanel(panel: SelectionPanel, count: SelectionCount, ticked: Selection<Channel>, ranked: RankedList, lists: ChannelLists, level: RenderLevel, heightScale: Float, modifier: Modifier = Modifier) =
    OrganizePanel(selectionCount(count), panel.entries.size, panel.entries.indexOf(panel.selected), ENTRY_HEIGHT, level, heightScale, modifier.testTag(MENU_TAG)) { index, line ->
        val entry = panel.entries[index]
        Entry(selectionLabel(entry, ranked, lists), entry == panel.selected, entry == BatchAction.HIDE, level, line, selectionAside(entry, ticked, lists))
    }

/** What an entry of the panel does, in the words of the user. */
@Composable
internal fun selectionLabel(entry: MenuEntry, ranked: RankedList, lists: ChannelLists): String = when (entry) {
    // The personal group, or the playlist, to put what is ticked in.
    is AddToGroup -> ranked.titleOf(entry.group)
    is AddToPlaylist -> lists.playlistOf(entry.playlist)?.name.orEmpty()
    else -> selectionLabel(entry)
}

/** What tells a playlist from the others: that it has all of what is [ticked], or how many channels it has; null for any other entry. */
@Composable
private fun selectionAside(entry: MenuEntry, ticked: Selection<Channel>, lists: ChannelLists): String? {
    val key = (entry as? AddToPlaylist)?.playlist ?: return null
    val hasAll = remember(key, ticked, lists) {
        val its = lists.playlistGroups.firstOrNull { it.key == key }?.channels.orEmpty()
        ticked.channels.all { it !in lists.channels || it in its }
    }
    return lists.playlistOf(key)?.aside(hasAll)
}

/** [entry] as it is to be read aloud. */
@Composable
internal fun selectionSpoken(entry: MenuEntry, ticked: Selection<Channel>, ranked: RankedList, lists: ChannelLists): String =
    listOfNotNull(selectionLabel(entry, ranked, lists), selectionAside(entry, ticked, lists)).joinToString(", ")

@Composable
internal fun selectionLabel(entry: MenuEntry): String = stringResource(
    when (entry) {
        BatchAction.REMOVE_FROM_RECENT -> Res.string.menu_remove_recent
        BatchAction.HIDE -> Res.string.selection_hide
        BatchAction.MOVE -> Res.string.selection_move
        BatchAction.ADD_TO_GROUP -> Res.string.selection_add_to_group
        BatchAction.ADD_TO_PLAYLIST -> Res.string.menu_add_to_playlist
        BatchAction.REMOVE_FROM_GROUP -> Res.string.selection_remove_from_group
        BatchAction.ADD_FAVOURITES -> Res.string.menu_add_favourite
        BatchAction.REMOVE_FAVOURITES -> Res.string.menu_remove_favourite
        SelectionEntry.SELECT_ALL_IN_GROUP -> Res.string.selection_tick_all
        SelectionEntry.SELECT_ALL -> Res.string.selection_tick_all_items
        SelectionEntry.UNSELECT_ALL -> Res.string.selection_untick_all
        SelectionEntry.SHOW_AGAIN -> Res.string.hidden_items_show_action
        SelectionEntry.END_SELECTION -> Res.string.selection_end
        MenuAction.NEW_GROUP -> Res.string.selection_new_group
        MenuAction.NEW_PLAYLIST -> Res.string.menu_new_playlist
        else -> error("$entry is not of the selection")
    },
)

/** How many of the hidden items are ticked. */
@Composable
internal fun itemsTicked(count: Int): String =
    if (count == 0) stringResource(Res.string.selection_none) else pluralStringResource(Res.plurals.selection_items_ticked, count, LocalFormats.current.number(count))

/** How many channels and groups are ticked, in the list. */
@Composable
internal fun selectionCount(count: SelectionCount): String {
    val formats = LocalFormats.current
    return when {
        count.total == 0 -> stringResource(Res.string.selection_none)
        count.groups == 0 -> pluralStringResource(Res.plurals.selection_channels_ticked, count.channels, formats.number(count.channels))
        count.channels == 0 -> pluralStringResource(Res.plurals.selection_groups_ticked, count.groups, formats.number(count.groups))
        else -> stringResource(
            Res.string.selection_both_ticked,
            pluralStringResource(Res.plurals.selection_channels, count.channels, formats.number(count.channels)),
            pluralStringResource(Res.plurals.selection_groups, count.groups, formats.number(count.groups)),
        )
    }
}

/**
 * Under the list while ticking, never under the remote: how much is ticked, told after each change, what can be done to it, and how.
 * [actions] are those that hold for all of it.
 */
@Composable
internal fun SelectionBar(count: SelectionCount, actions: List<BatchAction>, modifier: Modifier = Modifier) {
    val offered = when {
        actions.isNotEmpty() -> actions.map { selectionLabel(it) }.joinToString(", ")
        count.total > 0 -> stringResource(Res.string.selection_no_common_action)
        else -> null
    }
    SelectionBar(selectionCount(count), offered, modifier)
}

/** The same bar, [told] being how much is ticked and [offered] what can be done to it. */
@Composable
internal fun SelectionBar(told: String, offered: String?, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    val style = cadranText(13.sp).copy(fontWeight = FontWeight.Bold)
    Row(
        modifier
            .background(CadranColors.SurfaceActive, shape)
            .border(1.dp, MaterialTheme.colorScheme.primary, shape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            told, Modifier.testTag(SELECTION_COUNT_TAG).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.primary, style = style, maxLines = 1,
        )
        // However many actions, the way to them stays whole.
        offered?.let {
            Text(it, Modifier.weight(1f, fill = false).testTag(SELECTION_ACTIONS_TAG), color = CadranColors.Text, style = style.copy(fontWeight = FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(stringResource(Res.string.selection_hold_ok), color = MaterialTheme.colorScheme.primary, style = style, maxLines = 1)
    }
}

/**
 * Whether to give up the [count] items ticked. The remote starts on going on, as does Back: one Back too many must not lose them. Left and Right
 * alone move between the answers, and Left past them goes on too.
 */
@Composable
internal fun LeaveSelectionDialog(count: Int, onLeave: () -> Unit, onStay: () -> Unit) =
    SelectionQuestion(stringResource(Res.string.selection_leave_title), itemsTicked(count), Res.string.selection_leave, Res.string.selection_continue, onLeave, onStay, Modifier.testTag(LEAVE_SELECTION_TAG))

/** Whether to show again the [count] items ticked, which may be all that was ever hidden: Back does not take it back. */
@Composable
internal fun ShowAgainDialog(count: Int, onShow: () -> Unit, onCancel: () -> Unit) =
    SelectionQuestion(pluralStringResource(Res.plurals.hidden_items_show_question, count, LocalFormats.current.number(count)), null, Res.string.hidden_items_show_action, Res.string.ask_cancel, onShow, onCancel)

/** The remote starts on [no], which Back answers as well. */
@Composable
private fun SelectionQuestion(title: String, text: String?, yes: StringResource, no: StringResource, onYes: () -> Unit, onNo: () -> Unit, modifier: Modifier = Modifier) = CadranDialog(onNo, modifier.asking(title, text)) {
    val first = remember { FocusRequester() }
    Text(title, style = MaterialTheme.typography.titleLarge)
    text?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val within = Modifier.focusProperties {
            up = FocusRequester.Cancel
            down = FocusRequester.Cancel
        }
        Button(onYes, within, colors = cadranButtonColors()) { Text(stringResource(yes)) }
        Button(onNo, within.focusRequester(first), colors = cadranButtonColors()) { Text(stringResource(no)) }
    }
    LaunchedEffect(Unit) { first.requestFocus() }
}

/** On how much is ticked. */
internal const val SELECTION_COUNT_TAG = "selection-count"

/** On what can be done to it. */
internal const val SELECTION_ACTIONS_TAG = "selection-actions"

internal const val LEAVE_SELECTION_TAG = "leave-selection"
