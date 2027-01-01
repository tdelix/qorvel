package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.groups_mode_provider
import io.github.zimbrel.qorvel.resources.groups_unnamed
import io.github.zimbrel.qorvel.resources.guide_forget
import io.github.zimbrel.qorvel.resources.guide_remind
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.list_no_replay
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.list_on_air
import io.github.zimbrel.qorvel.resources.list_preparing
import io.github.zimbrel.qorvel.resources.list_rank_country
import io.github.zimbrel.qorvel.resources.list_rank_country_theme
import io.github.zimbrel.qorvel.resources.list_rank_theme
import io.github.zimbrel.qorvel.resources.list_watch_again
import io.github.zimbrel.qorvel.resources.search_programmes
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.organize.SameChannel
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.ChannelEngines
import io.github.zimbrel.qorvel.ui.ChannelLogo
import io.github.zimbrel.qorvel.ui.HiddenItems
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.guide.Airing
import io.github.zimbrel.qorvel.ui.guide.ReminderSaid
import io.github.zimbrel.qorvel.ui.guide.isSettled
import io.github.zimbrel.qorvel.ui.keys.LineAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.MousePress
import io.github.zimbrel.qorvel.ui.numbered
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.rememberLogoReads
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.ui.reminders.rememberProgrammeReminders
import io.github.zimbrel.qorvel.ui.same.SameAsked
import io.github.zimbrel.qorvel.ui.sourceId
import java.util.Locale
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.jetbrains.compose.resources.stringResource

/** What the list of the channels reads: the groups in a ranking, what each channel shows now, its programmes, and the [reminders] of those to come. */
class ChannelListSource(
    val groups: (ListGrouping) -> Flow<List<LiveGroup>?>,
    val now: (Channel) -> Flow<String?>,
    val programmes: (Channel) -> Flow<List<ListedProgramme>>,
    val clock: Clock = Clock.System,
    val reminders: ReminderSource = ReminderSource.NONE,
    /** The group of the channels watched last is opened: their order is to be that of now. */
    val onRecent: () -> Unit = {},
    /** Runs as long as the groups show, once they are drawn. */
    val whileShown: suspend () -> Unit = {},
) {
    constructor(data: AppData, language: String = Locale.getDefault().language) : this(
        groups = { ranking -> data.groupsWithRecent(ranking).onStart { data.readRecentAgain() } },
        now = { channel -> data.onAir(channel, language).map { it.current?.title } },
        programmes = { channel -> data.programmes(channel, language) },
        clock = data.clock,
        reminders = ReminderSource(data, language),
        onRecent = data::readRecentAgain,
        whileShown = data::whileOtherListsAreRead,
    )
}

/**
 * How the viewer changes the list: [hidden] is what the profile hid, [edits] carries out what the menu of a channel or of a group offers, and
 * [correctionsOf] a channel gives back the name of its provider. [pin] asks for that of the profile, for the changes a child's needs it for.
 * [engineOf] tells what was chosen to read a channel, null where one engine reads them all; behind a proxy, where one does, no other is offered and what was chosen is kept.
 * [same] is what several sources have in common, null with a single one: it is looked for as long as it is collected.
 * [source] is the one whose list it is, null where there is one list of them all: there is another one of these for another source, which answers nothing that was asked over this one.
 */
class ListEditing(
    val hidden: Flow<List<HiddenItem>>,
    val edits: ListEdits,
    val correctionsOf: suspend (Channel) -> ChannelCorrections? = { null },
    val pin: PinSource? = null,
    val engineOf: ((Channel) -> Flow<EngineChoice>)? = null,
    val same: Flow<SameList?> = flowOf(null),
    val source: String? = null,
)

private val RANKINGS = listOf(
    ListGrouping.COUNTRY to Res.string.list_rank_country,
    ListGrouping.THEME to Res.string.list_rank_theme,
    ListGrouping.COUNTRY_THEME to Res.string.list_rank_country_theme,
    // As the providers sort them, in their own order.
    ListGrouping.PROVIDER to Res.string.groups_mode_provider,
)

/**
 * The channels in groups that open one at a time, each line with its name and what the channel shows now, in the ranking chosen of
 * four. The programmes of a channel take the place of the list where it has less than 840 dp, whatever the window, and stand beside it beyond: the past ones that the provider
 * keeps are seen again from their beginning, the one on air too, and a touch on one to come sets its reminder or takes it off.
 *
 * With [editing], each channel and each group has its menu, and the hidden items are shown in place of the list; nothing to show says so and leads
 * to them. Without it, the list only shows, and the programmes have their own button. From a menu, channels are ticked to be changed together, or
 * moved: the list then has two bars of its own, and a touch on a channel never plays it. [rankingsOnOneLine] leaves the list the height a phone
 * held sideways lacks: the rankings then go along under the finger.
 *
 * With a mouse, a click with Ctrl or Shift ticks a channel or all those up to it, and the menus open where it is. The arrows go from line to
 * line, Home and End to the first and the last; Enter on the channel that plays asks for its picture alone, [onWhole].
 */
@Composable
fun ChannelListScreen(
    source: ChannelListSource,
    current: Channel?,
    onWatch: (Channel) -> Unit,
    onReplay: (Channel, LiveReplay) -> Unit,
    editing: ListEditing?,
    modifier: Modifier = Modifier,
    held: HeldChannelList = remember { HeldChannelList() },
    rankingsOnOneLine: Boolean = false,
    onWhole: (() -> Unit)? = null,
) {
    var state by held::state
    val groups by produceState<List<LiveGroup>?>(null, source, state.ranking) { source.groups(state.ranking).collect { value = it } }
    val shown = groups
    if (shown != null) LaunchedEffect(source) {
        withFrameNanos { }
        source.whileShown()
    }
    // The group of the channel that plays is open when the list first shows, whatever the ranking: its neighbours are a touch away. Those
    // watched last are not.
    LaunchedEffect(shown, current) {
        if (!held.isOpenedForCurrent && shown != null && state.open == null && state.programmesOf == null) {
            shown.firstOrNull { group -> !group.isRecent && group.channels.any { it.has(current) } }?.let { state = state.toggled(it.key); held.isOpenedForCurrent = true }
        }
    }
    // The list and what changes it do not come at once when another source shows: nothing is asked over one that would be written in the other.
    val edited = editing?.takeIf { its -> its.source == null || shown?.sourceId()?.let { it == its.source } != false }
    val hidden by key(edited) { produceState<List<HiddenItem>?>(null) { edited?.hidden?.collect { value = it } } }
    val aims = LocalKeyAim.current
    // What was opened over the list of another source goes with it.
    val of = edited?.source?.let { shown?.sourceId() }
    var menu by remember(edited, of) { mutableStateOf<ItemMenu?>(null) }
    var engineAskedFor by remember(edited, of) { mutableStateOf<LiveChannel?>(null) }
    var separatedFrom by remember(edited, of) { mutableStateOf<LiveChannel?>(null) }
    var sameAskedFor by remember(edited, of) { mutableStateOf<SameChannel?>(null) }
    // Looked for once a menu may tell of it.
    val same by produceState<SameList?>(null, edited, menu?.channel != null) { if (menu?.channel != null) edited?.same?.collect { value = it } else value = null }
    if (edited != null && held.showsHidden) {
        HiddenItems(hidden, edited, onClose = { held.showsHidden = false }, modifier, held.hiddenTicks, held.leavingHidden)
        return
    }
    if (edited != null) {
        NameAsked(edited, shown.orEmpty())
        PinAsked(edited)
        engineAskedFor?.let { row -> edited.engineOf?.let { EngineAsked(row, it, edited.edits) { engineAskedFor = null } } }
        separatedFrom?.let { row -> SeparateAsked(row, edited.edits) { separatedFrom = null } }
        sameAskedFor?.let { its -> SameAsked(its, edited) { sameAskedFor = null } }
        ArrangingEnds(held, edited.edits)
    }
    menu?.let { opened ->
        val offered = remember(opened, shown, hidden, same) { opened.actions(shown.orEmpty(), state.ranking, hidden.orEmpty().mapTo(HashSet()) { it.item }, hasEngines = edited?.engineOf != null && ChannelEngines.isOffered(), same) }
        ItemMenuSheet(opened, offered, onClose = { menu = null }, onChoose = { action ->
            menu = null
            // The list may give its place to another screen, and finds its line again after it.
            if (aims.isOn) held.line?.let { held.aim = LineAim.Line(it) }
            when (action) {
                is AlsoAt -> sameAskedFor = action.same
                ItemAction.PROGRAMMES -> state = state.programmesFor(opened.channel?.channel)
                ItemAction.HIDDEN_ITEMS -> held.showsHidden = true
                ItemAction.CHOOSE_ENGINE -> engineAskedFor = opened.channel
                ItemAction.SEPARATE_VARIANT -> separatedFrom = opened.channel
                ItemAction.SELECT -> {
                    held.anchor = opened.channel?.channel
                    held.selection = opened.channel?.let { ListSelection(setOf(it.channel)) } ?: ListSelection(emptySet(), setOf(opened.group.key))
                }
                ItemAction.TICK_ALL -> {
                    held.selection = ListSelection(emptySet()).allToggled(opened.group)
                    state = state.copy(open = opened.group.key)
                }
                // As it is now: it may have changed under the menu.
                ItemAction.MOVE -> held.move = if (opened.channel == null) ListMove.ofGroups(shown.orEmpty(), setOf(opened.group.key))
                else shown?.firstOrNull { it.key == opened.group.key }?.let { ListMove.of(it, setOf(opened.channel.channel)) }
                else -> edited?.edits?.let { edits -> opened.gesture(action)?.let { edits.make(it, opened.named(action)) } }
            }
        })
    }
    val move = held.move
    if (edited != null && move != null) {
        val isWriting by edited.edits.isWriting.collectAsState()
        Column(modifier.fillMaxSize()) {
            MovingList(held, move, isWriting, onSave = { held.saveMove(shown.orEmpty(), edited.edits) }, Modifier.weight(1f))
            EditTold(edited.edits)
        }
        return
    }
    val selection = held.selection?.takeIf { edited != null }
    val ticked = remember(selection, shown) { selection?.presentIn(shown.orEmpty()).orEmpty() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val beside = !programmesOverList(maxWidth.value)
        Column(Modifier.fillMaxSize()) {
            if (selection != null) {
                val tickedGroups = remember(selection, shown) { selection.groupsIn(shown.orEmpty()).size }
                val hasActions = remember(selection, shown, state.open) { selection.actions(shown.orEmpty(), state.open).isNotEmpty() }
                SelectionHeader(ticked.size, tickedGroups, hasActions) { held.leaving.leave { held.selection = null } }
                LeavingAsked(held.leaving, ticked.size + tickedGroups) { held.selection = null }
            }
            else if (state.programmesOf == null || beside) Rankings(state.ranking, rankingsOnOneLine) { state = state.ranked(it) }
            when {
                shown == null -> Said(stringResource(Res.string.list_preparing))
                shown.none { it.channels.isNotEmpty() } -> Empty({ held.showsHidden = true }.takeIf { !hidden.isNullOrEmpty() })
                else -> {
                    // One hidden since, or gone, leaves its place to the list.
                    val channelRow = remember(shown, state.programmesOf) {
                        state.programmesOf?.let { asked -> shown.firstNotNullOfOrNull { group -> group.channels.firstOrNull { it.has(asked) } } }
                    }
                    val list: @Composable (Modifier) -> Unit = { m ->
                        Groups(shown, state.open, current, source, { if (it == RECENT && state.open != it) source.onRecent(); state = state.toggled(it) }, onWatch, { state = state.programmesFor(it) }, { item: ItemMenu -> menu = item }.takeIf { edited != null }, held, m, selection, onWhole)
                    }
                    val panel: @Composable (Modifier) -> Unit = { m ->
                        channelRow?.let { Programmes(it.name, it.channel, it.hasReplay, source, { state = state.programmesFor(null) }, onWatch, onReplay, m) }
                    }
                    when {
                        channelRow == null || selection != null -> list(Modifier.weight(1f))
                        beside -> Row(Modifier.weight(1f)) { list(Modifier.weight(1f)); panel(Modifier.weight(1f)) }
                        else -> panel(Modifier.weight(1f))
                    }
                }
            }
            if (edited != null && selection != null) SelectionFooter(held, selection, ticked, shown.orEmpty(), state.open, edited.edits) {
                held.move = if (selection.groups.isNotEmpty() && ticked.isEmpty()) selection.moveOfGroups(shown.orEmpty())
                else shown?.firstOrNull { it.key == state.open }?.let { group -> ListMove.of(group, ticked.mapTo(HashSet()) { it.channel }) }
            }
            editing?.let { EditTold(it.edits) }
        }
    }
}

@Composable
private fun Rankings(selected: ListGrouping, onOneLine: Boolean, onChoose: (ListGrouping) -> Unit) {
    val chips = @Composable {
        RANKINGS.forEach { (ranking, label) ->
            val on = ranking == selected
            val place = remember { BringIntoViewRequester() }
            LaunchedEffect(on) { if (on && onOneLine) place.bringIntoView() }
            Box(
                Modifier.bringIntoViewRequester(place).heightIn(min = 48.dp).background(if (on) LocalUiAppColors.current.accent else CadranColors.Surface, RoundedCornerShape(10.dp))
                    .selectable(on, role = Role.Tab) { onChoose(ranking) }.padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { BasicText(stringResource(label), style = text(13, if (on) CadranColors.OnAccent else CadranColors.Text, FontWeight.Bold), maxLines = 1) }
        }
    }
    val spaced = Arrangement.spacedBy(8.dp)
    if (onOneLine) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), spaced) { chips() }
    // On a second line where the texts of the device are large or the list is narrow: none is cut.
    else FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = spaced, verticalArrangement = spaced) { chips() }
}

@Composable
private fun Said(message: String) =
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { BasicText(message, style = text(15, CadranColors.TextSecondary)) }

/** No channel to show, as on the TV: that some are for adults is not said. */
@Composable
fun NoChannel() = Said(stringResource(Res.string.list_empty))

/** Everything is hidden, or nothing came in: the list says so and leads to what was hidden. */
@Composable
private fun Empty(onHidden: (() -> Unit)?) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(stringResource(Res.string.list_empty), style = text(15, CadranColors.TextSecondary))
        if (onHidden != null) Box(
            Modifier.heightIn(min = 48.dp).background(LocalUiAppColors.current.accent, RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onHidden).padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) { BasicText(stringResource(Res.string.hidden_items_title), style = text(15, CadranColors.OnAccent, FontWeight.Bold)) }
    }
}

@Composable
private fun Groups(
    groups: List<LiveGroup>, open: String?, current: Channel?, source: ChannelListSource,
    onToggle: (String) -> Unit, onWatch: (Channel) -> Unit, onProgrammes: (Channel) -> Unit, onMenu: ((ItemMenu) -> Unit)?, held: HeldChannelList, modifier: Modifier,
    selection: ListSelection?, onWhole: (() -> Unit)?,
) {
    val scroll = held.scroll
    val onSelect = { it: ListSelection -> held.selection = it }
    val logos = rememberLogoReads(scroll, groups)
    val press = remember { MousePress() }
    val lines = remember(groups, open, selection == null) { linesOf(groups, open, selection != null) }
    LineAims(held, lines, groups, open, current)
    // A click on a channel that is not being ticked yet, with the keys held.
    val clicked = { group: LiveGroup, row: LiveChannel ->
        val ticked = selection ?: ListSelection(emptySet())
        when {
            onMenu == null -> onWatch(row.channel)
            press.extends -> {
                if (selection == null) held.anchor = row.channel
                onSelect(ticked.extended(held.anchor, row.channel, group))
            }
            selection != null || press.ticks -> onSelect(ticked.toggled(row.channel).also { if (row.channel in it.channels) held.anchor = row.channel })
            else -> onWatch(row.channel)
        }
    }
    LazyColumn(press.noted(modifier.fillMaxWidth()).homeAndEnd(held), scroll) {
        groups.forEach { group ->
            item(group.key) {
                val isOpen = group.key == open
                val title = group.title()
                val openMenu = remember(group, onMenu, selection == null) { onMenu?.takeIf { selection == null }?.let { { it(ItemMenu(group, at = press.at)) } } }
                val menuLabel = openMenu?.let { menuLabel(title) }
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(CadranColors.Surface), verticalAlignment = Alignment.CenterVertically) {
                    // Its box ticks the group itself; the rest of the line opens it still, for its channels to be ticked one by one.
                    if (selection != null && !group.isComposed) TickGroup(title, group.key in selection.groups) { onSelect(selection.toggledGroup(group.key)) }
                    Row(
                        Modifier.aimedLine(held, group.key).weight(1f).fillMaxHeight().heightIn(min = 52.dp).touched(openMenu, menuLabel) { onToggle(group.key) }
                            // Whether it is open is said by the screen reader in its own words.
                            .semantics { if (isOpen) collapse { onToggle(group.key); true } else expand { onToggle(group.key); true } }
                            .padding(start = if (selection != null && !group.isComposed) 0.dp else 16.dp, end = if (openMenu == null) 16.dp else 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(title, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        SignImage(if (isOpen) Sign.CLOSE else Sign.OPEN, CadranColors.TextSecondary, 22.sp)
                        if (openMenu != null && menuLabel != null) MenuButton(menuLabel, openMenu)
                    }
                }
            }
            if (group.key == open && selection != null) {
                item(allOf(group)) { TickAll(remember(selection, group) { selection.hasAllOf(group) }) { onSelect(selection.allToggled(group)) } }
            }
            if (group.key == open) items(group.channels, key = { lineOf(group, it) }) { row ->
                val now by produceState<String?>(null, row.channel) { source.now(row.channel).collect { value = it } }
                val openMenu = remember(group, row, onMenu, selection == null) { onMenu?.takeIf { selection == null }?.let { { it(ItemMenu(group, row, press.at)) } } }
                val menuLabel = openMenu?.let { menuLabel(row.name) }
                Row(
                    Modifier.aimedLine(held, lineOf(group, row)).entered(onWhole.takeIf { selection == null && row.has(current) })
                        .fillMaxWidth().heightIn(min = 56.dp).background(if (row.has(current)) CadranColors.SurfaceActive else Color.Transparent)
                        .then(
                            if (selection == null) Modifier.touched(openMenu, menuLabel) { clicked(group, row) }
                            else Modifier.toggleable(row.channel in selection.channels, role = Role.Checkbox) { clicked(group, row) },
                        )
                        .padding(start = if (logos == null && selection == null) 24.dp else 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selection != null) Box(Modifier.padding(end = 12.dp)) { Tick(row.channel in selection.channels) }
                    logos?.let { ChannelLogo(row.channel, row.name, row.number, it, Modifier.padding(end = 12.dp)) }
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            BasicText(row.name.numbered(row.number, row.showsNumber), Modifier.weight(1f, fill = false), style = text(15, if (row.has(current)) LocalUiAppColors.current.accent else CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            SeveralQualities(row.line)
                        }
                        // What the channel shows now, under its name; a line that says so when no guide covers it.
                        BasicText(now ?: stringResource(Res.string.list_no_guide), style = text(13, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (openMenu != null && menuLabel != null) MenuButton(menuLabel, openMenu) else if (selection == null) Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onProgrammes(row.channel) }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                        BasicText(stringResource(Res.string.search_programmes), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** What the group is called: by the app for a country, a theme or the favourites, else by the provider or the viewer. Never by its code. */
@Composable
internal fun LiveGroup.title(): String = when (val container = if (isRecent) OrderContainer.Recent else OrderContainer.decode(key)) {
    null, is ProviderGroup, is PersonalGroup -> name.orEmpty().ifEmpty { stringResource(Res.string.groups_unnamed) }
    else -> fullTitle(container, name)
}

@Composable
private fun Programmes(
    name: String, channel: Channel, hasReplay: Boolean, source: ChannelListSource,
    onBack: () -> Unit, onWatch: (Channel) -> Unit, onReplay: (Channel, LiveReplay) -> Unit, modifier: Modifier,
) {
    val list by produceState<List<ListedProgramme>>(emptyList(), channel) { source.programmes(channel).collect { value = it } }
    val formats = LocalUiFormats.current
    val now = timeBy(source.clock)
    val reminders = rememberProgrammeReminders(source.reminders)
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable(role = Role.Button, onClick = onBack).heightIn(min = 48.dp).padding(end = 12.dp), contentAlignment = Alignment.CenterStart) { BackLabel() }
            BasicText(name, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (list.isEmpty()) Said(stringResource(Res.string.list_no_guide)) else LazyColumn(Modifier.fillMaxWidth()) {
            items(list, key = { it.start.toEpochMilliseconds() }) { programme ->
                val onAir = programme.start <= now && programme.stop > now
                val past = programme.stop <= now
                val slot = ReplaySlot(programme.start, programme.stop)
                val replay = LiveReplay(slot, programme.title)
                val airing = remember(channel, programme) { Airing(channel, programme) }
                val isToCome = !onAir && !past
                val isSettled = isSettled(airing, onAir to past)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clickable(role = Role.Button, enabled = !past || hasReplay) {
                            if (isToCome) reminders.toggle(channel, programme) else if (isSettled) { if (onAir) onWatch(channel) else onReplay(channel, replay) }
                        }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        BasicText(programme.title ?: stringResource(Res.string.list_no_title), style = text(15, if (past && !hasReplay) CadranColors.TextSecondary else CadranColors.Text, FontWeight.Bold), maxLines = 2)
                        BasicText(formats.time(programme.start) + " – " + formats.time(programme.stop), style = text(13, CadranColors.TextSecondary))
                        ReminderSaid(airing, reminders)
                    }
                    when {
                        onAir -> {
                            BasicText(stringResource(Res.string.list_on_air), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold))
                            // The one on air seen again from its beginning, where the provider keeps it.
                            if (hasReplay) Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onReplay(channel, replay) }.padding(start = 12.dp), contentAlignment = Alignment.Center) {
                                BasicText(stringResource(Res.string.list_watch_again), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold))
                            }
                        }
                        past -> BasicText(stringResource(if (hasReplay) Res.string.list_watch_again else Res.string.list_no_replay), style = text(13, if (hasReplay) LocalUiAppColors.current.accent else CadranColors.TextSecondary, FontWeight.Bold))
                        else -> BasicText(
                            stringResource(if (reminders.isSet(channel, programme.start)) Res.string.guide_forget else Res.string.guide_remind),
                            Modifier.padding(start = 12.dp), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold),
                        )
                    }
                }
            }
        }
    }
}
