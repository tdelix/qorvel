package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.ListItem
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
import io.github.zimbrel.qorvel.resources.hidden_items_help
import io.github.zimbrel.qorvel.resources.hidden_items_help_many
import io.github.zimbrel.qorvel.resources.hidden_items_none
import io.github.zimbrel.qorvel.resources.hidden_items_show
import io.github.zimbrel.qorvel.resources.hidden_items_theme
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.menu_help
import io.github.zimbrel.qorvel.resources.playlist_missing_unnamed
import io.github.zimbrel.qorvel.resources.rail_movies
import io.github.zimbrel.qorvel.resources.rail_series
import io.github.zimbrel.qorvel.resources.selection_help
import io.github.zimbrel.qorvel.tv.channels.Tick
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.channels.tickSpoken
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The hidden [items], in the order they are listed, and the one the remote is on: none when there is no item; [ticks] while OK ticks them. */
data class HiddenItems(val items: List<HiddenItem>, val selected: Int, val ticks: HiddenTicks? = null) {
    internal val all: List<ListItem> by lazy { items.map { it.item } }

    /** How many of them are ticked. */
    internal val count: Int by lazy { ticks?.let { its -> all.count { it in its.ticked } } ?: 0 }
}

/** [items] as the keys left them. */
internal fun OrganizeMode.HiddenItems.shown(items: List<HiddenItem>): HiddenItems = items.map { it.item }.let { all -> HiddenItems(items, indexIn(all), ticksIn(all)) }

/** What the keys do over them. */
internal fun HiddenItems.help(): StringResource = when {
    ticks?.panel != null -> Res.string.menu_help
    ticks != null -> Res.string.selection_help
    items.isEmpty() -> Res.string.hidden_items_help
    else -> Res.string.hidden_items_help_many
}

/**
 * [hidden] over the list: what each is, and what OK does of the one the remote is on. While OK ticks them, how many are takes the place of the
 * title; what can be done to them goes over them, and [onAnswer] has the answer to what is asked of them.
 */
@Composable
internal fun HiddenItemsPanel(hidden: HiddenItems, level: RenderLevel, heightScale: Float, onAnswer: (isYes: Boolean) -> Unit, modifier: Modifier = Modifier) {
    val ticks = hidden.ticks
    val title = if (ticks == null) stringResource(Res.string.hidden_items_title) else itemsTicked(hidden.count)
    Box(modifier) {
        val entry = ticks?.entryIn(hidden.all)
        // Under what goes over them, the keys are not for them.
        CompositionLocalProvider(LocalLineKeys provides LocalLineKeys.current.takeIf { entry == null }) {
            PanelLines(
                title, hidden.items.size, line = { hidden.items.getOrNull(it)?.line(ticks) }, stringResource(Res.string.hidden_items_none), hidden.selected, level, heightScale, KIND_WIDTH,
                Modifier.testTag(HIDDEN_ITEMS_TAG), isHeldToo = true,
            )
        }
        if (entry != null) {
            val entries = ticks.entriesIn(hidden.all)
            OrganizePanel(title, entries.size, entries.indexOf(entry), ENTRY_HEIGHT, level, heightScale, Modifier.align(Alignment.TopEnd).width(ACTIONS_WIDTH).testTag(MENU_TAG)) { index, line ->
                Entry(selectionLabel(entries[index]), entries[index] == entry, isHiding = false, level, line)
            }
        }
    }
    when (ticks?.asks) {
        HiddenTicks.Question.LEAVE -> LeaveSelectionDialog(hidden.count, onLeave = { onAnswer(true) }, onStay = { onAnswer(false) })
        HiddenTicks.Question.SHOW -> ShowAgainDialog(hidden.count, onShow = { onAnswer(true) }, onCancel = { onAnswer(false) })
        null -> Unit
    }
}

@Composable
private fun HiddenItem.line(ticks: HiddenTicks?) = PanelLine(
    kind(), title(), if (isGone) stringResource(Res.string.hidden_items_gone) else null, if (ticks == null) action() else "",
    ticks?.let { if (item in it.ticked) Tick.ALL else Tick.NONE },
)

/** What to read aloud: the item the remote is on, or that there is none; how many are ticked, for a tick may be of others. */
@Composable
internal fun HiddenItems.spoken(): String {
    val line = items.getOrNull(selected)?.line(ticks) ?: return stringResource(Res.string.hidden_items_none)
    val its = ticks ?: return line.spoken()
    its.entryIn(all)?.let { return selectionLabel(it) }
    return listOfNotNull(line.spoken(), line.tick?.let { tickSpoken(it) }, itemsTicked(count)).joinToString(", ")
}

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

/** Over them, what they are stays in sight beside it. */
private val ACTIONS_WIDTH = 230.dp

internal const val HIDDEN_ITEMS_TAG = "hidden-items"
