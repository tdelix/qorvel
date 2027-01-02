package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import io.github.zimbrel.qorvel.core.catchup.keptReplayDays
import io.github.zimbrel.qorvel.core.db.DayProgrammes
import io.github.zimbrel.qorvel.core.db.GuideDay
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.data_error_title
import io.github.zimbrel.qorvel.resources.groups_unnamed
import io.github.zimbrel.qorvel.resources.guide_forget
import io.github.zimbrel.qorvel.resources.guide_remind
import io.github.zimbrel.qorvel.resources.guide_today
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.list_no_programme_that_day
import io.github.zimbrel.qorvel.resources.list_no_replay
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.list_on_air
import io.github.zimbrel.qorvel.resources.list_preparing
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
import io.github.zimbrel.qorvel.ui.guide.ProgrammeKind
import io.github.zimbrel.qorvel.ui.guide.ReminderSaid
import io.github.zimbrel.qorvel.ui.guide.channelDays
import io.github.zimbrel.qorvel.ui.guide.isSettled
import io.github.zimbrel.qorvel.ui.guide.kindOf
import io.github.zimbrel.qorvel.ui.keys.LineAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.MousePress
import io.github.zimbrel.qorvel.ui.numbered
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.TabsRow
import io.github.zimbrel.qorvel.ui.rememberLogoReads
import io.github.zimbrel.qorvel.ui.reminders.ProgrammeReminders
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.ui.reminders.rememberProgrammeReminders
import io.github.zimbrel.qorvel.ui.same.SameAsked
import io.github.zimbrel.qorvel.ui.sourceId
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.jetbrains.compose.resources.stringResource

/** What the list of the channels reads: the groups in a ranking, what each channel shows now, its programmes of a day, and the [reminders] of those to come. */
class ChannelListSource(
    val groups: (ListGrouping) -> Flow<List<LiveGroup>?>,
    val now: (Channel) -> Flow<String?>,
    /** What a channel shows on each day asked, one at a time: nothing is asked of a provider for it. */
    val programmes: (Channel, days: Flow<GuideDay>) -> Flow<DayProgrammes>,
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
        programmes = { channel, days -> data.programmesOn(channel, days, language) },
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

/**
 * The channels in groups that open one at a time, each line with its name and what the channel shows now, in the ranking chosen of
 * four by the first line of the list, which goes up with it, or from the short banner above. The programmes of a channel take the place of the list where it has less than 840 dp, whatever the window, and stand beside it beyond, a day at a time: those of its replay, today, and those to come. The past ones that the provider
 * keeps are seen again from their beginning, the one on air too, and a touch on one to come sets its reminder or takes it off.
 *
 * With [editing], each channel and each group has its menu, and the hidden items are shown in place of the list; nothing to show says so and leads
 * to them. Without it, the list only shows, and the programmes have their own button. From a menu, channels are ticked to be changed together, or
 * moved: the list then has two bars of its own, and a touch on a channel never plays it.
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
    // Held here: the list may come under the menu that is open.
    val opensRankings = remember { mutableStateOf(false) }
    val ranking: (@Composable () -> Unit)? = if (selection == null) ({ RankingLine(held, opensRankings) }) else null
    // Until it is known to be whole: the line would come and go.
    val place = LocalRankingPlace.current?.takeIf { it.isShort != false }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val beside = !programmesOverList(maxWidth.value)
        Column(Modifier.fillMaxSize()) {
            if (selection != null) {
                val tickedGroups = remember(selection, shown) { selection.groupsIn(shown.orEmpty()).size }
                val hasActions = remember(selection, shown, state.open) { selection.actions(shown.orEmpty(), state.open).isNotEmpty() }
                SelectionHeader(ticked.size, tickedGroups, hasActions) { held.leaving.leave { held.selection = null } }
                LeavingAsked(held.leaving, ticked.size + tickedGroups) { held.selection = null }
            }
            when {
                shown == null -> {
                    // Under a short banner it would go to that one as the list comes, and its menu with it.
                    if (place == null) ranking?.invoke()
                    Said(stringResource(Res.string.list_preparing))
                }
                // Another ranking may be had from there too.
                shown.none { it.channels.isNotEmpty() } -> {
                    ranking?.invoke()
                    Empty({ held.showsHidden = true }.takeIf { !hidden.isNullOrEmpty() })
                }
                else -> {
                    // One hidden since, or gone, leaves its place to the list.
                    val channelRow = remember(shown, state.programmesOf) {
                        state.programmesOf?.let { asked -> shown.firstNotNullOfOrNull { group -> group.channels.firstOrNull { it.has(asked) } } }
                    }
                    val list: @Composable (Modifier) -> Unit = { m ->
                        if (place != null && ranking != null) RanksIn(place, held)
                        Groups(shown, state.open, current, source, { if (it == RECENT && state.open != it) source.onRecent(); state = state.toggled(it) }, onWatch, { state = state.programmesFor(it) }, { item: ItemMenu -> menu = item }.takeIf { edited != null }, held, m, selection, onWhole, ranking.takeIf { place == null })
                    }
                    val panel: @Composable (Modifier) -> Unit = { m ->
                        // Another channel beside the list starts anew: nothing of the former shows under its name, nor places its programmes.
                        channelRow?.let { key(it.channel) { Programmes(it, held.programmes, source, takesKeys = !beside, { state = state.programmesFor(null) }, onWatch, onReplay, m) } }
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

/** The line of the rankings is in the banner of [place], as long as [held] shows its groups. */
@Composable
private fun RanksIn(place: HeldBanner, held: HeldChannelList) = DisposableEffect(place, held) {
    place.ranks = held
    onDispose { place.ranks = null }
}

/** The key of the line of the rankings in the list: no group has it. */
private const val RANKING = "ranking"

@Composable
private fun Groups(
    groups: List<LiveGroup>, open: String?, current: Channel?, source: ChannelListSource,
    onToggle: (String) -> Unit, onWatch: (Channel) -> Unit, onProgrammes: (Channel) -> Unit, onMenu: ((ItemMenu) -> Unit)?, held: HeldChannelList, modifier: Modifier,
    selection: ListSelection?, onWhole: (() -> Unit)?, ranking: (@Composable () -> Unit)?,
) {
    val scroll = held.scroll
    val onSelect = { it: ListSelection -> held.selection = it }
    val logos = rememberLogoReads(scroll, groups)
    val press = remember { MousePress() }
    val lines = remember(groups, open, selection == null) { linesOf(groups, open, selection != null) }
    LineAims(held, lines, groups, open, current, above = if (ranking == null) 0 else 1)
    // Gone while channels are ticked or moved, it comes back above a list that is at its top: that one would keep its first group there, and it would be out of sight.
    SideEffect {
        if (ranking != null && !held.hadRanking && !scroll.canScrollBackward) scroll.requestScrollToItem(0)
        held.hadRanking = ranking != null
    }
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
        if (ranking != null) item(RANKING) { ranking() }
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

/** What the channel of [row] shows on a day, which the line over it chooses: as far back as its replay goes, and the days to come. Opened by the keys in the place of the list, it [takesKeys]. */
@Composable
private fun Programmes(
    row: LiveChannel, held: HeldProgrammes, source: ChannelListSource, takesKeys: Boolean,
    onBack: () -> Unit, onWatch: (Channel) -> Unit, onReplay: (Channel, LiveReplay) -> Unit, modifier: Modifier,
) {
    val channel = row.channel
    val formats = LocalUiFormats.current
    val now = timeBy(source.clock)
    val days = remember(now, row.hasReplay, row.replayDays) { channelDays(now, keptReplayDays(row.hasReplay, row.replayDays)) }
    val today = days.first { now in it }
    // One that has gone out of the replay since leaves its place to today.
    val day = days.firstOrNull { it.start == held.day } ?: today
    val asked = rememberUpdatedState(day)
    val read by produceState<DayProgrammes?>(null, source) {
        value = null
        source.programmes(channel, snapshotFlow { asked.value }).collect { value = it }
    }
    // Never those of one day under another.
    val ofDay = read?.takeIf { it.day == day }
    val list = ofDay?.programmes
    val isUnread = ofDay?.isUnread == true
    val reminders = rememberProgrammeReminders(source.reminders)
    val aims = LocalKeyAim.current
    SideEffect {
        if (list.isNullOrEmpty() || held.placed == day.start) return@SideEffect
        held.placed = day.start
        // What is on is in sight, after the one before it, or the last one where the guide stopped; another day is shown from its start.
        val next = list.indexOfFirst { it.stop > now }.let { if (it < 0) list.size else it }
        held.scroll.requestScrollToItem(if (day == today) (next - 1).coerceAtLeast(0) else 0)
    }
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable(role = Role.Button, onClick = onBack).heightIn(min = 48.dp).padding(end = 12.dp), contentAlignment = Alignment.CenterStart) { BackLabel() }
            BasicText(row.name, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TabsRow(days, day, key = { it.start.toEpochMilliseconds() }, onChoose = { held.day = if (it == today) null else it.start }, before = 1, said = { formats.day(it.start) }, takesKeys = { (takesKeys && aims.isOn && !held.hadKeys).also { held.hadKeys = true } }) {
            if (it == today) stringResource(Res.string.guide_today) else formats.shortDay(it.start)
        }
        when {
            list == null -> Unit
            isUnread -> Said(stringResource(Res.string.data_error_title))
            list.isEmpty() -> Said(stringResource(if (day == today) Res.string.list_no_guide else Res.string.list_no_programme_that_day))
            else -> LazyColumn(Modifier.fillMaxWidth(), held.scroll) {
                items(list, key = { it.start.toEpochMilliseconds() }) { ProgrammeLine(remember(channel, it) { Airing(channel, it) }, row, now, reminders, onWatch, onReplay) }
            }
        }
    }
}

@Composable
private fun ProgrammeLine(airing: Airing, row: LiveChannel, now: Instant, reminders: ProgrammeReminders, onWatch: (Channel) -> Unit, onReplay: (Channel, LiveReplay) -> Unit) {
    val (channel, programme) = airing
    val formats = LocalUiFormats.current
    val kind = kindOf(programme, row.hasReplay, row.replayDays, now)
    val isSettled = isSettled(airing, kind)
    val replay = { onReplay(channel, LiveReplay(ReplaySlot(programme.start, programme.stop), programme.title)) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = Role.Button, enabled = kind != ProgrammeKind.OVER) {
                if (kind == ProgrammeKind.TO_COME) reminders.toggle(channel, programme) else if (isSettled) { if (kind == ProgrammeKind.ON_AIR) onWatch(channel) else replay() }
            }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(programme.title ?: stringResource(Res.string.list_no_title), style = text(15, if (kind == ProgrammeKind.OVER) CadranColors.TextSecondary else CadranColors.Text, FontWeight.Bold), maxLines = 2)
            BasicText(formats.time(programme.start) + " – " + formats.time(programme.stop), style = text(13, CadranColors.TextSecondary))
            ReminderSaid(airing, reminders)
        }
        when (kind) {
            ProgrammeKind.ON_AIR -> {
                BasicText(stringResource(Res.string.list_on_air), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold))
                // The one on air seen again from its beginning, where the provider keeps it.
                if (row.hasReplay) Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = replay).padding(start = 12.dp), contentAlignment = Alignment.Center) {
                    BasicText(stringResource(Res.string.list_watch_again), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold))
                }
            }
            ProgrammeKind.REPLAYABLE -> BasicText(stringResource(Res.string.list_watch_again), Modifier.padding(start = 12.dp), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold))
            ProgrammeKind.OVER -> BasicText(stringResource(Res.string.list_no_replay), Modifier.padding(start = 12.dp), style = text(13, CadranColors.TextSecondary, FontWeight.Bold))
            ProgrammeKind.TO_COME -> BasicText(
                stringResource(if (reminders.isSet(channel, programme.start)) Res.string.guide_forget else Res.string.guide_remind),
                Modifier.padding(start = 12.dp), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold),
            )
        }
    }
}
