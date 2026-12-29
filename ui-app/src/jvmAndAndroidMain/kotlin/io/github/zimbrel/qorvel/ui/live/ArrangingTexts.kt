package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.batch_channels_hidden
import io.github.zimbrel.qorvel.resources.list_moving_at
import io.github.zimbrel.qorvel.resources.move_down
import io.github.zimbrel.qorvel.resources.move_first
import io.github.zimbrel.qorvel.resources.move_last
import io.github.zimbrel.qorvel.resources.move_up
import io.github.zimbrel.qorvel.resources.selection_channels
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** [count] channels, in words. */
@Composable
internal fun channelsCounted(count: Int): String = pluralStringResource(Res.plurals.selection_channels, count, LocalUiFormats.current.number(count))

/** What is moved, and the row it would take. */
@Composable
internal fun ListMove.placeText(): String =
    stringResource(Res.string.list_moving_at, moved.singleOrNull()?.name?.shortened() ?: channelsCounted(moved.size), to + 1, shown.size)

/** Short enough for the row to be read after it. */
private fun String.shortened(): String = if (length <= LONGEST_NAME) this else take(LONGEST_NAME - 1).trimEnd() + "…"

private const val LONGEST_NAME = 28

/** What is told once [count] channels are hidden together. */
@Composable
internal fun channelsHiddenText(count: Int): String = pluralStringResource(Res.plurals.batch_channels_hidden, count, LocalUiFormats.current.number(count))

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
