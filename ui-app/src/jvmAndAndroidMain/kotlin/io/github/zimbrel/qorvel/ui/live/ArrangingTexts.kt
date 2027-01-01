package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.batch_both_hidden
import io.github.zimbrel.qorvel.resources.batch_channels_hidden
import io.github.zimbrel.qorvel.resources.batch_countries_hidden
import io.github.zimbrel.qorvel.resources.batch_groups_hidden
import io.github.zimbrel.qorvel.resources.batch_items_shown
import io.github.zimbrel.qorvel.resources.batch_recent_removed
import io.github.zimbrel.qorvel.resources.list_moving_at
import io.github.zimbrel.qorvel.resources.move_down
import io.github.zimbrel.qorvel.resources.move_first
import io.github.zimbrel.qorvel.resources.move_last
import io.github.zimbrel.qorvel.resources.move_up
import io.github.zimbrel.qorvel.resources.organize_group_hidden
import io.github.zimbrel.qorvel.resources.selection_both_ticked
import io.github.zimbrel.qorvel.resources.selection_channels
import io.github.zimbrel.qorvel.resources.selection_channels_ticked
import io.github.zimbrel.qorvel.resources.selection_groups
import io.github.zimbrel.qorvel.resources.selection_groups_ticked
import io.github.zimbrel.qorvel.resources.selection_no_common_action
import io.github.zimbrel.qorvel.resources.selection_none
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LiveRow
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** [count] channels, in words. */
@Composable
internal fun channelsCounted(count: Int): String = pluralStringResource(Res.plurals.selection_channels, count, LocalUiFormats.current.number(count))

/** [count] groups, in words. */
@Composable
internal fun groupsCounted(count: Int): String = pluralStringResource(Res.plurals.selection_groups, count, LocalUiFormats.current.number(count))

/** What is ticked, and that nothing can be done to all of it where that is so. */
@Composable
internal fun tickedText(channels: Int, groups: Int, hasActions: Boolean): String {
    val formats = LocalUiFormats.current
    val count = when {
        channels + groups == 0 -> return stringResource(Res.string.selection_none)
        groups == 0 -> pluralStringResource(Res.plurals.selection_channels_ticked, channels, formats.number(channels))
        channels == 0 -> pluralStringResource(Res.plurals.selection_groups_ticked, groups, formats.number(groups))
        else -> stringResource(Res.string.selection_both_ticked, channelsCounted(channels), groupsCounted(groups))
    }
    return if (hasActions) count else count + "\n" + stringResource(Res.string.selection_no_common_action)
}

/** What the line is called. */
@Composable
internal fun LiveRow.title(): String = if (this is LiveGroup) title() else name.orEmpty()

/** What is moved, and the row it would take. */
@Composable
internal fun ListMove.placeText(): String {
    val what = moved.singleOrNull()?.title()?.shortened() ?: if (group == null) groupsCounted(moved.size) else channelsCounted(moved.size)
    return stringResource(Res.string.list_moving_at, what, to + 1, shown.size)
}

/** Short enough for the row to be read after it. */
private fun String.shortened(): String = if (length <= LONGEST_NAME) this else take(LONGEST_NAME - 1).trimEnd() + "…"

private const val LONGEST_NAME = 28

/** What is told once [count] channels are hidden together. */
@Composable
internal fun channelsHiddenText(count: Int): String = pluralStringResource(Res.plurals.batch_channels_hidden, count, LocalUiFormats.current.number(count))

/** What is told once [channels] and [groups], the keys of some, are hidden together; [group] is the name of the group where one alone is. */
@Composable
internal fun hiddenText(channels: Int, groups: Set<String>, group: String): String {
    val formats = LocalUiFormats.current
    return when {
        groups.isEmpty() -> channelsHiddenText(channels)
        channels > 0 -> stringResource(Res.string.batch_both_hidden, channelsCounted(channels), groupsCounted(groups.size))
        groups.size == 1 -> stringResource(Res.string.organize_group_hidden, group)
        else -> pluralStringResource(
            if (groups.all { OrderContainer.decode(it) is Country }) Res.plurals.batch_countries_hidden else Res.plurals.batch_groups_hidden, groups.size, formats.number(groups.size),
        )
    }
}

/** What is told once [count] channels are taken out of those watched last together. */
@Composable
internal fun recentRemovedText(count: Int): String = pluralStringResource(Res.plurals.batch_recent_removed, count, LocalUiFormats.current.number(count))

/** What is told once [count] hidden items are shown again together. */
@Composable
internal fun itemsShownText(count: Int): String = pluralStringResource(Res.plurals.batch_items_shown, count, LocalUiFormats.current.number(count))

/** What a button does with the channels moved. */
@Composable
internal fun MoveStep.text(): String = stringResource(
    when (this) {
        MoveStep.FIRST -> Res.string.move_first
        MoveStep.UP -> Res.string.move_up
        MoveStep.DOWN -> Res.string.move_down
        MoveStep.LAST -> Res.string.move_last
    },
)
