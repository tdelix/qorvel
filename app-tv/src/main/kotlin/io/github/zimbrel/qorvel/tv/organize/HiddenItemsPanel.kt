package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.channel_quality_and_count
import io.github.zimbrel.qorvel.resources.hidden_items_channel
import io.github.zimbrel.qorvel.resources.hidden_items_country
import io.github.zimbrel.qorvel.resources.hidden_items_delete
import io.github.zimbrel.qorvel.resources.hidden_items_gone
import io.github.zimbrel.qorvel.resources.hidden_items_group
import io.github.zimbrel.qorvel.resources.hidden_items_none
import io.github.zimbrel.qorvel.resources.hidden_items_show
import io.github.zimbrel.qorvel.resources.hidden_items_theme
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.playlist_missing_unnamed
import io.github.zimbrel.qorvel.resources.rail_movies
import io.github.zimbrel.qorvel.resources.rail_series
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import org.jetbrains.compose.resources.stringResource

/** The hidden [items], in the order they are listed, and the one the remote is on: none when there is no item. */
data class HiddenItems(val items: List<HiddenItem>, val selected: Int)

/** [hidden] over the list: what each is, and what OK does of the one the remote is on. */
@Composable
internal fun HiddenItemsPanel(hidden: HiddenItems, level: RenderLevel, heightScale: Float, modifier: Modifier = Modifier) {
    val lines = hidden.items.map { it.line() }
    PanelLines(
        stringResource(Res.string.hidden_items_title), lines.size, lines::getOrNull, stringResource(Res.string.hidden_items_none), hidden.selected, level, heightScale, KIND_WIDTH,
        modifier.testTag(HIDDEN_ITEMS_TAG),
    )
}

@Composable
private fun HiddenItem.line() = PanelLine(kind(), title(), if (isGone) stringResource(Res.string.hidden_items_gone) else null, action())

/** What to read aloud: the item the remote is on, or that there is none. */
@Composable
internal fun HiddenItems.spoken(): String = items.getOrNull(selected)?.line()?.spoken() ?: stringResource(Res.string.hidden_items_none)

@Composable
private fun HiddenItem.kind(): String = stringResource(
    when (val its = item) {
        is Channel -> Res.string.hidden_items_channel
        is Country -> Res.string.hidden_items_country
        is Theme -> Res.string.hidden_items_theme
        is TitleCategory -> if (its.kind == TitleKind.MOVIES) Res.string.rail_movies else Res.string.rail_series
        else -> Res.string.hidden_items_group
    },
)

@Composable
internal fun HiddenItem.title(): String {
    (item as? OrderContainer)?.let { return fullTitle(it, name) }
    val named = name ?: if (item is Channel) stringResource(Res.string.playlist_missing_unnamed) else ""
    return if (qualities > 1) stringResource(Res.string.channel_quality_and_count, named, qualities.toString()) else named
}

/** Nothing is left to show again of a channel that is gone. */
@Composable
private fun HiddenItem.action(): String = stringResource(if (isGone) Res.string.hidden_items_delete else Res.string.hidden_items_show)

private val KIND_WIDTH = 50.dp

internal const val HIDDEN_ITEMS_TAG = "hidden-items"
