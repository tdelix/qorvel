package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.channel_quality_and_count
import io.github.zimbrel.qorvel.resources.groups_unnamed
import io.github.zimbrel.qorvel.resources.hidden_items_channel
import io.github.zimbrel.qorvel.resources.hidden_items_country
import io.github.zimbrel.qorvel.resources.hidden_items_gone
import io.github.zimbrel.qorvel.resources.hidden_items_group
import io.github.zimbrel.qorvel.resources.hidden_items_none
import io.github.zimbrel.qorvel.resources.hidden_items_show_action
import io.github.zimbrel.qorvel.resources.hidden_items_show_question
import io.github.zimbrel.qorvel.resources.hidden_items_theme
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.menu_select_many
import io.github.zimbrel.qorvel.resources.profiles_delete
import io.github.zimbrel.qorvel.resources.rail_movies
import io.github.zimbrel.qorvel.resources.rail_series
import io.github.zimbrel.qorvel.resources.selection_end
import io.github.zimbrel.qorvel.resources.selection_items_ticked
import io.github.zimbrel.qorvel.resources.selection_none
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.live.ActionBar
import io.github.zimbrel.qorvel.ui.live.ArrangingHeader
import io.github.zimbrel.qorvel.ui.live.BarAction
import io.github.zimbrel.qorvel.ui.live.EditTold
import io.github.zimbrel.qorvel.ui.live.LeavingAsked
import io.github.zimbrel.qorvel.ui.live.LeavingTicks
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.Named
import io.github.zimbrel.qorvel.ui.live.PinAsked
import io.github.zimbrel.qorvel.ui.live.Tick
import io.github.zimbrel.qorvel.ui.live.TickAll
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.settings.Question
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * [HiddenItemsScreen] over what [editing] carries out, and tells. From a child's profile the PIN is asked for once, as long as it is open.
 *
 * @param items null until they are read.
 * @param sources the names of the sources, where the one of a category is to be told.
 * @param held what is ticked of them to be shown again at once, null when a touch shows one again; kept, with the way out of it, [leaving], by the
 *   screen that Back is of. Null where nothing keeps it: it is lost with this screen, which then asks before any other is gone to.
 */
@Composable
internal fun HiddenItems(
    items: List<HiddenItem>?, editing: ListEditing, onClose: () -> Unit, modifier: Modifier = Modifier, held: MutableState<Set<ListItem>?>? = null,
    leaving: LeavingTicks = remember { LeavingTicks() }, sources: Map<String, String> = emptyMap(),
) = Column(modifier.fillMaxSize()) {
    val edits = editing.edits
    val own = remember { mutableStateOf<Set<ListItem>?>(null) }
    val ticks = held ?: own
    DisposableEffect(edits) { onDispose(edits::forgetPin) }
    PinAsked(editing, isKept = true)
    var asked by remember { mutableStateOf<OrganizeGesture.ShowAll?>(null) }
    // As what is ticked in the list. Whoever comes back may not be the one who was asked.
    OnDeparture { asked = null; ticks.value = null }
    val isWriting by edits.isWriting.collectAsState()
    // Over once nothing of what was ticked is hidden any more: what is not written, or waits for the PIN, stays ticked.
    val ticked = ticks.value?.takeIf { its -> its.isEmpty() || items == null || items.any { it.item in its } }
    LaunchedEffect(ticked == null) { if (ticked == null) ticks.value = null }
    BackStep(ticked != null) { leaving.leave { ticks.value = null } }
    if (ticked != null && held == null) LeaveStep { go -> leaving.leave(go) { ticks.value = null } }
    if (ticked != null) LeavingAsked(leaving, items.orEmpty().count { it.item in ticked }) { ticks.value = null }
    HiddenItemsScreen(
        items.orEmpty(), onShow = { edits.make(OrganizeGesture.Show(it.item), Named(channel = it.name, isGone = it.isGone)) }, onClose, Modifier.weight(1f),
        ticked, onTick = { if (it == null) leaving.leave { ticks.value = null } else ticks.value = it }, onShowTicked = {
            val again = OrganizeGesture.ShowAll(items.orEmpty().map { it.item }.filterTo(LinkedHashSet()) { it in ticked.orEmpty() })
            // Asked of several alone: nothing hides them all at once afterwards.
            if (again.items.size >= 2) asked = again else edits.make(again)
        }.takeIf { !isWriting }, sources,
    )
    asked?.let { gesture ->
        val count = gesture.items.size
        Question(
            pluralStringResource(Res.plurals.hidden_items_show_question, count, LocalUiFormats.current.number(count)), message = null, stringResource(Res.string.hidden_items_show_action),
            onCancel = { asked = null },
        ) { asked = null; edits.make(gesture) }
    }
    EditTold(edits)
}

/**
 * What the profile hid, in the order it is listed: what each is, and its name. A touch on a line has [onShow] show it again, or delete one
 * that is gone from its source, of which nothing else is left. A long one ticks it, as each touch does from then on until [ticked] is null
 * again: [onShowTicked], null while it cannot, is for all of them at once.
 */
@Composable
internal fun HiddenItemsScreen(
    items: List<HiddenItem>, onShow: (HiddenItem) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
    ticked: Set<ListItem>? = null, onTick: (Set<ListItem>?) -> Unit = {}, onShowTicked: (() -> Unit)? = null,
    sources: Map<String, String> = emptyMap(),
) {
    val count = if (ticked == null) 0 else items.count { it.item in ticked }
    Column(modifier.fillMaxSize()) {
        if (ticked != null) ArrangingHeader(
            stringResource(Res.string.selection_end), { onTick(null) },
            if (count == 0) stringResource(Res.string.selection_none) else pluralStringResource(Res.plurals.selection_items_ticked, count, LocalUiFormats.current.number(count)),
        ) else {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.CenterStart) { BackLabel() }
                // A long touch is never the only way.
                if (items.size > 1) Box(Modifier.weight(1f, fill = false).heightIn(min = 48.dp).clickable(role = Role.Button) { onTick(emptySet()) }.padding(horizontal = 16.dp), Alignment.CenterEnd) {
                    BasicText(stringResource(Res.string.menu_select_many), style = text(15, LocalUiAppColors.current.accent, FontWeight.Bold, TextAlign.End))
                }
            }
            BasicText(
                stringResource(Res.string.hidden_items_title), style = text(22, CadranColors.Text, FontWeight.ExtraBold),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
            )
        }
        if (items.isEmpty()) BasicText(stringResource(Res.string.hidden_items_none), style = text(15, CadranColors.TextSecondary), modifier = Modifier.padding(16.dp))
        else LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            if (ticked != null) item("all") { TickAll(count == items.size) { onTick(if (count == items.size) emptySet() else items.mapTo(HashSet()) { it.item }) } }
            items(items, key = { it.item.encode() }) { hidden ->
                val isTicked = ticked != null && hidden.item in ticked
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).then(
                        if (ticked == null) Modifier.combinedClickable(role = Role.Button, onLongClickLabel = stringResource(Res.string.menu_select_many), onLongClick = { onTick(setOf(hidden.item)) }) { onShow(hidden) }
                        else Modifier.toggleable(isTicked, role = Role.Checkbox) { onTick(if (isTicked) ticked - hidden.item else ticked + hidden.item) },
                    ).padding(horizontal = 16.dp, vertical = 6.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    if (ticked != null) Tick(isTicked)
                    Column(Modifier.weight(1f)) {
                        BasicText(hidden.title(), style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val kind = listOfNotNull(hidden.kind(), (hidden.item as? TitleCategory)?.let { sources[it.sourceId] }?.let { providerName(it) }).joinToString(" · ")
                        BasicText(if (hidden.isGone) "$kind · ${stringResource(Res.string.hidden_items_gone)}" else kind, style = text(13, CadranColors.TextSecondary))
                    }
                    if (ticked == null) BasicText(
                        stringResource(if (hidden.isGone) Res.string.profiles_delete else Res.string.hidden_items_show_action), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold),
                    )
                }
            }
        }
        if (ticked != null) stringResource(Res.string.hidden_items_show_action).let { ActionBar(BarAction(Sign.SHOW, it, it, isOffered = count > 0 && onShowTicked != null) { onShowTicked?.invoke() }) }
    }
}

@Composable
private fun HiddenItem.kind(): String = stringResource(
    when (val item = item) {
        is Channel -> Res.string.hidden_items_channel
        is Country -> Res.string.hidden_items_country
        is Theme -> Res.string.hidden_items_theme
        is TitleCategory -> if (item.kind == TitleKind.MOVIES) Res.string.rail_movies else Res.string.rail_series
        else -> Res.string.hidden_items_group
    },
)

@Composable
internal fun HiddenItem.title(): String = when (val item = item) {
    is ProviderGroup -> name.orEmpty().ifEmpty { stringResource(Res.string.groups_unnamed) }
    is OrderContainer -> fullTitle(item, name)
    else -> if (qualities > 1) stringResource(Res.string.channel_quality_and_count, providerName(name.orEmpty()), LocalUiFormats.current.number(qualities)) else name.orEmpty()
}
