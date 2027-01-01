package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.menu_add_to_playlist
import io.github.zimbrel.qorvel.resources.menu_remove_favourite
import org.jetbrains.compose.resources.stringResource

/**
 * On the card of [title], under what plays it: what puts it among the favourites or takes it out of them, and what adds it to a playlist, as the
 * menu of the wall does. Side by side where both are whole, else one under the other. The last of them reads the [summary] on.
 *
 * @param onFocused whether one of them has the remote.
 */
@Composable
internal fun ListButtons(title: MovieEntry, lists: OwnListGestures, summary: SummaryReading, onFocused: (Boolean) -> Unit) {
    val first = remember { FocusRequester() }
    // As it was laid out last: read by the keys alone.
    var isInRow by remember { mutableStateOf(false) }
    val towardsStart = arrowTowardsStart()
    val isFavourite = lists.isFavourite(title)
    Layout(
        {
            CardButton(Modifier.readsOn(summary) { isInRow }.focusRequester(first).testTag(CARD_FAVOURITE_TAG), { lists.turnFavourite(title) }) {
                // As wide whichever it says: the button beside it stays where it is.
                Box(Modifier.weight(1f), Alignment.Center) {
                    val add = stringResource(Res.string.menu_add_favourite)
                    val remove = stringResource(Res.string.menu_remove_favourite)
                    Text(if (isFavourite) remove else add, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (isFavourite) add else remove, Modifier.alpha(0f).clearAndSetSemantics {}, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            CardButton(
                stringResource(Res.string.menu_add_to_playlist),
                Modifier.readsOn(summary).onPreviewKeyEvent { event ->
                    // The arrow that closes the card goes to the button before this one first.
                    (isInRow && event.key == towardsStart).also { if (it && event.type == KeyEventType.KeyDown) first.requestFocus() }
                }.testTag(CARD_PLAYLIST_TAG),
            ) { lists.openPlaylists(title, TitlesMenuSide.AT_THE_END) }
        },
        Modifier.onFocusChanged { onFocused(it.hasFocus) },
    ) { buttons, constraints ->
        val gap = BUTTONS_GAP.roundToPx()
        val wanted = buttons.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val row = wanted.sum() + gap * (buttons.size - 1)
        val fits = row <= constraints.maxWidth
        isInRow = fits
        val stacked = maxOf(CARD_BUTTON.roundToPx(), wanted.max()).coerceAtMost(constraints.maxWidth)
        val placed = buttons.mapIndexed { index, button -> button.measure(Constraints.fixedWidth(if (fits) wanted[index] else stacked)) }
        if (fits) layout(row, placed.maxOf { it.height }) {
            var x = 0
            placed.forEach { it.placeRelative(x, 0); x += it.width + gap }
        } else layout(stacked, placed.sumOf { it.height } + gap * (placed.size - 1)) {
            var y = 0
            placed.forEach { it.placeRelative(0, y); y += it.height + gap }
        }
    }
}

private val BUTTONS_GAP = 12.dp

internal const val CARD_FAVOURITE_TAG = "card-favourite"
internal const val CARD_PLAYLIST_TAG = "card-playlist"
