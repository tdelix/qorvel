package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.batch_categories_hidden
import io.github.zimbrel.qorvel.resources.menu_hidden_items
import io.github.zimbrel.qorvel.resources.menu_hide_category
import io.github.zimbrel.qorvel.resources.menu_hide_many_categories
import io.github.zimbrel.qorvel.resources.menu_move
import io.github.zimbrel.qorvel.resources.organize_category_hidden
import io.github.zimbrel.qorvel.resources.organize_moved
import io.github.zimbrel.qorvel.resources.selection_categories_ticked
import io.github.zimbrel.qorvel.resources.selection_end
import io.github.zimbrel.qorvel.resources.selection_hide
import io.github.zimbrel.qorvel.resources.selection_none
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.HiddenItems
import io.github.zimbrel.qorvel.ui.LeaveStep
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.live.ActionBar
import io.github.zimbrel.qorvel.ui.live.ArrangingHeader
import io.github.zimbrel.qorvel.ui.live.BarAction
import io.github.zimbrel.qorvel.ui.live.LeavingAsked
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.ListMove
import io.github.zimbrel.qorvel.ui.live.MovingList
import io.github.zimbrel.qorvel.ui.live.Tick
import io.github.zimbrel.qorvel.ui.live.TickAll
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.providerName
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What the viewer does with the categories of a [source], among those of the same provider alone: each keeps its own block. The titles without a category have
 * none to hide nor to move.
 */
@Stable
internal class CategoryGestures(private val source: MoviesSource, private val held: HeldMovies, private val gestures: TitleGestures, private val hasHidden: Boolean) {
    private class Asked(val category: MovieCategory, val at: Offset?)

    private var asked by mutableStateOf<Asked?>(null)

    /** What opens the menu of [category], null where there is nothing to do with it. */
    fun menuOf(category: MovieCategory): (() -> Unit)? =
        if (gestures.isOffered && category.key != null && source.organizerOf(category.sourceId) != null) ({ asked = Asked(category, gestures.press.at) }) else null

    /** The menu asked for, [all] being the categories as they are now. */
    @Composable
    fun Content(all: List<MovieCategory>) {
        val menu = asked ?: return
        val category = menu.category
        val its = all.arrangedOf(category.sourceId)
        // It may be gone under the menu, and so may what the viewer is shown.
        val isThere = gestures.isOffered && category in its
        LaunchedEffect(isThere) { if (!isThere) asked = null }
        if (!isThere) return
        val name = category.name.orEmpty()
        key(menu) {
            Menu(
                menu.at, name,
                listOfNotNull(
                    if (its.size < 2) null else stringResource(Res.string.menu_move) to { asked = null; held.move = ListMove.ofGroups(its.asGroups(), setOf(category.groupKey)) },
                    stringResource(Res.string.menu_hide_category, providerName(name)) to { asked = null; hide(category) },
                    if (its.size < 2) null else stringResource(Res.string.menu_hide_many_categories) to { asked = null; held.ticks = TickedCategories(category.sourceId, setOfNotNull(category.key)) },
                    if (!hasHidden) null else stringResource(Res.string.menu_hidden_items) to { asked = null; held.showsHidden = true },
                ),
                onClose = { asked = null },
            )
        }
    }

    private fun hide(category: MovieCategory) = hideAll(category.sourceId, listOf(category)) { stringResource(Res.string.organize_category_hidden, providerName(category.name.orEmpty())) }

    /** Hides [those] of the source [sourceId] at once, which [done] tells; they stay ticked if that is not done. */
    private fun hideAll(sourceId: String, those: List<MovieCategory>, done: @Composable () -> String) {
        val organizer = source.organizerOf(sourceId) ?: return gestures.refuse()
        val names = those.mapNotNull { one -> one.key?.let { it to one.name.orEmpty() } }.toMap()
        gestures.write(done, takeBack = { organizer.show(names.keys) == GestureEnd.Done }, then = { held.ticks = null }) { organizer.hide(names) }
    }

    fun hideTicked(those: List<MovieCategory>) {
        val sourceId = held.ticks?.sourceId ?: return
        if (those.isNotEmpty() && !gestures.isWriting) hideAll(sourceId, those) { pluralStringResource(Res.plurals.batch_categories_hidden, those.size, LocalUiFormats.current.number(those.size)) }
    }

    /** Writes where the category moved is among [all], or says that it cannot be: it is gone from them, or its source is. As it was, nothing is written. */
    fun saveMove(all: List<MovieCategory>) {
        val move = held.move ?: return
        if (gestures.isWriting) return
        if (!move.hasChanged()) return held.endArranging()
        val sourceId = move.sourceId ?: return gestures.refuse()
        val organizer = source.organizerOf(sourceId)
        val groups = all.arrangedOf(sourceId).asGroups()
        val asked = if (move.isWholeIn(groups)) move.gesture(groups) as? OrganizeGesture.MoveGroups else null
        val key = asked?.groups?.singleOrNull()?.let(::categoryKey)
        if (organizer == null || asked == null || key == null) return gestures.refuse()
        gestures.write({ stringResource(Res.string.organize_moved) }, then = held::endArranging) { organizer.move(key, asked.after?.let(::categoryKey), asked.before?.let(::categoryKey)) }
    }
}

/** The list that moves lines knows them as groups, by the source and the key that a category has too. */
private val MovieCategory.groupKey: String get() = ProviderGroup(sourceId, key.orEmpty()).encode()

private fun List<MovieCategory>.asGroups(): List<LiveGroup> = map { LiveGroup(it.groupKey, it.name, emptyList()) }

private fun categoryKey(group: String): String? = (OrderContainer.decode(group) as? ProviderGroup)?.key

private val ListMove.sourceId: String? get() = (moved.firstOrNull() as? LiveGroup)?.let { OrderContainer.decode(it.key) as? ProviderGroup }?.sourceId

/** Those of the source [sourceId] that can be hidden and moved: the titles without a category come last, and stay there. */
private fun List<MovieCategory>.arrangedOf(sourceId: String): List<MovieCategory> = filter { it.sourceId == sourceId && it.key != null }

/** Whether what is being moved or ticked in [this] is of a source that is not among [sources]. */
internal fun HeldMovies.arrangesNoneOf(sources: Set<String>): Boolean = isArranging && (ticks?.sourceId ?: move?.sourceId) !in sources

/** The category being moved, or those being ticked to be hidden, of one source, in place of the rows. */
@Composable
internal fun Arranging(held: HeldMovies, categories: CategoryGestures, gestures: TitleGestures, all: List<MovieCategory>) {
    val move = held.move
    val ticks = held.ticks
    val sourceId = ticks?.sourceId ?: move?.sourceId ?: return
    val its = remember(all, sourceId) { all.arrangedOf(sourceId) }
    Column(Modifier.fillMaxSize()) {
        its.firstOrNull()?.source?.let {
            BasicText(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = text(13, CadranColors.TextSecondary, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (move != null) MovingList(held, move, gestures.isWriting, onSave = { categories.saveMove(all) }, Modifier.weight(1f))
        else if (ticks != null) Ticking(held, ticks, its, gestures.isWriting, categories::hideTicked, Modifier.weight(1f))
    }
}

/** One that leaves the list stays ticked: it counts again once it is back. */
@Composable
internal fun Ticking(held: HeldMovies, ticks: TickedCategories, all: List<MovieCategory>, isWriting: Boolean, onHide: (List<MovieCategory>) -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize()) {
    val those = all.filter { it.key in ticks.keys }
    val end = { held.ticks = null }
    LeaveStep { go -> held.leaving.leave(go, end) }
    LeavingAsked(held.leaving, those.size, end)
    ArrangingHeader(
        stringResource(Res.string.selection_end), { held.leaving.leave(end = end) },
        if (those.isEmpty()) stringResource(Res.string.selection_none) else pluralStringResource(Res.plurals.selection_categories_ticked, those.size, LocalUiFormats.current.number(those.size)),
    )
    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
        item("all") {
            TickAll(those.size == all.size) { held.ticks = ticks.copy(keys = if (those.size == all.size) emptySet() else ticks.keys + all.mapNotNull { it.key }) }
        }
        items(all, key = { it.groupKey }) { category ->
            val key = category.key ?: return@items
            val isTicked = key in ticks.keys
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(isTicked, role = Role.Checkbox) { held.ticks = ticks.copy(keys = if (isTicked) ticks.keys - key else ticks.keys + key) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Tick(isTicked)
                BasicText(category.name.orEmpty(), Modifier.weight(1f), style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    val hide = stringResource(Res.string.selection_hide)
    ActionBar(BarAction(Sign.HIDE, hide, hide, isOffered = those.isNotEmpty() && !isWriting) { onHide(those) })
}

/** The categories of these titles that the profile hid, of any of the sources, whose [names] are told where there are several. */
@Composable
internal fun HiddenCategories(editing: ListEditing, names: Map<String, String>, onClose: () -> Unit) {
    val kind = LocalTitleWords.current.kind
    val hidden by produceState<List<HiddenItem>?>(null, editing, kind) { editing.hidden.collect { all -> value = all.filter { (it.item as? TitleCategory)?.kind == kind } } }
    HiddenItems(hidden, editing, onClose, sources = names)
}
