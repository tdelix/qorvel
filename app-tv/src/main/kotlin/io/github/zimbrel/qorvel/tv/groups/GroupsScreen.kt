package io.github.zimbrel.qorvel.tv.groups

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.groups_about_country
import io.github.zimbrel.qorvel.resources.groups_about_global
import io.github.zimbrel.qorvel.resources.groups_about_provider
import io.github.zimbrel.qorvel.resources.groups_help_entries
import io.github.zimbrel.qorvel.resources.groups_help_groups
import io.github.zimbrel.qorvel.resources.groups_help_mode
import io.github.zimbrel.qorvel.resources.groups_help_provider
import io.github.zimbrel.qorvel.resources.groups_mode_country
import io.github.zimbrel.qorvel.resources.groups_mode_global
import io.github.zimbrel.qorvel.resources.groups_mode_provider
import io.github.zimbrel.qorvel.resources.hidden_items_country
import io.github.zimbrel.qorvel.resources.hidden_items_theme
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.settings_group_fixes
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.LineMark
import io.github.zimbrel.qorvel.tv.channels.LinesAround
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.windowOf
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.remote.GestureTiming
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.LineKeys
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.actOn
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.rememberLineKeys
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What a press acts on: what the remote was on as it began, whatever takes its place meanwhile. [entry] is null for the group itself. */
private class Pressed(val group: ShownGroup, val entry: ListItem?)

/**
 * The groups in the place of the settings: as delivered, by country or by theme, with what tells the place of their channels. OK on a
 * channel, or on one of a theme or of a country, corrects it; OK held down, or Menu, on a group of a provider renames it or corrects all its
 * channels. From a child's profile each correction takes the PIN: it is the same for everyone.
 *
 * @param heightScale how much larger than designed the texts are.
 * @param inset where the channel that plays on under it has its picture: nothing is painted there.
 */
@Composable
internal fun BoxScope.GroupsScreen(
    lists: ChannelLists,
    source: GroupsSource,
    organizer: ListOrganizer,
    level: RenderLevel,
    heightScale: Float,
    inset: LiveInset?,
    notice: ListNotice,
    onClose: () -> Unit,
) {
    var kept by remember { mutableStateOf<GroupsState<ListItem>?>(null) }
    LaunchedEffect(source) { kept = openGroups(source.mode()) }
    val state = kept
    // Those of every mode together: the next key after the change of mode finds its groups there.
    val read by produceState(emptyMap<GroupMode, GroupsContent>(), lists) {
        value = withContext(Dispatchers.Default) { GroupMode.entries.associateWith { groupsContent(lists, it) } }
    }
    val content = read[state?.mode]
    val origins by produceState(emptyMap<Channel, ChannelOrigins>(), source, lists) { value = source.origins() }
    var ask by remember { mutableStateOf<GroupsAsk?>(null) }

    val shown by rememberUpdatedState(content)
    fun step(key: GroupsKey) {
        val before = kept ?: return
        val step = stepGroups(shown?.rows.orEmpty(), before, key)
        kept = step.state
        if (step.state.mode != before.mode) source.chooseMode(step.state.mode)
        if (step.closes) onClose()
    }
    fun underRemote(): Pressed? {
        val groups = shown?.groups.orEmpty()
        val position = kept?.positionIn(shown?.rows.orEmpty()) ?: return null
        val group = groups.getOrNull(position.group ?: return null)?.takeIf { position.focus != GroupsFocus.MODE } ?: return null
        return Pressed(group, position.entry?.let { group.row.entries[it] })
    }
    fun open(on: Pressed) {
        val entry = on.entry
        ask = when {
            entry is Channel -> GroupsAsk.OfChannel(entry, lists.channels[entry]?.name.orEmpty())
            entry != null -> GroupsAsk.Channels(on.group, entry)
            // That of the channels without any, and one its provider does not tell of, have no name: nothing can be written of them.
            else -> (on.group.container as? ProviderGroup)?.let { group -> on.group.name?.let { GroupsAsk.OfGroup(group, it) } }
        }
    }

    val keys = rememberLineKeys(
        onOk = {
            notice.hide()
            val on = underRemote()
            if (on?.entry != null) open(on) else step(GroupsKey.OK)
        },
        onHeld = {
            notice.hide()
            underRemote()?.let(::open)
        },
        onStep = { by -> repeat(abs(by)) { step(if (by < 0) GroupsKey.UP else GroupsKey.DOWN) } },
    )

    BackHandler { step(GroupsKey.BACK) }
    // From the column of the groups alone: from their channels it leads to that column, among the modes to the one before.
    val stepBack = rememberStepBack(onBack = { step(GroupsKey.BACK) }, goesOn = {
        val isPast = kept?.positionIn(shown?.rows.orEmpty())?.focus != GroupsFocus.GROUPS
        if (isPast) step(GroupsKey.LEFT)
        isPast
    })
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val direction = LocalLayoutDirection.current
    // What OK went down on; it acts as it comes up, for a window it opens not to take the rest of the press.
    var held by remember { mutableStateOf<Pressed?>(null) }
    var isHeld by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .testTag(GROUPS_TAG)
            // All of them: what is under it is not to be reached meanwhile.
            .onKeyEvent { event ->
                val isDown = event.type == KeyEventType.KeyDown
                if (isDown && event.nativeKeyEvent.repeatCount == 0) notice.hide()
                when {
                    stepBack.onKey(event) -> Unit
                    event.key in OK_KEYS -> when {
                        isDown && event.nativeKeyEvent.repeatCount == 0 -> {
                            held = underRemote()
                            isHeld = true
                        }
                        !isDown && isHeld -> {
                            isHeld = false
                            val on = held
                            if (on != null && (on.entry != null || event.isLong())) open(on) else step(GroupsKey.OK)
                        }
                    }
                    event.key == Key.Menu -> if (isDown && event.nativeKeyEvent.repeatCount == 0) underRemote()?.let(::open)
                    else -> {
                        val key = groupsKey(event.key, direction) ?: return@onKeyEvent false
                        if (isDown) step(key)
                    }
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
    )

    val position = state?.positionIn(content?.rows.orEmpty())
    val group = position?.group?.let { content?.groups?.get(it) }
    if (state != null && position != null) {
        val spoken = when {
            position.focus == GroupsFocus.MODE -> "${stringResource(state.mode.title)}, ${stringResource(state.mode.about)}"
            group == null -> if (content == null) "" else stringResource(Res.string.list_empty)
            position.entry != null -> entryText(group, group.row.entries[position.entry], lists, origins).spoken()
            else -> "${group.title()}, ${LocalFormats.current.number(group.channels.size)}"
        }
        Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = spoken })
        Column(
            Modifier.padding(start = 24.dp, top = LINES_TOP, bottom = 30.dp).width(if (inset == null) 890.dp else 580.dp).fillMaxHeight(),
            Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(Res.string.settings_group_fixes), color = CadranColors.Text, style = cadranTitle(20.sp), maxLines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                GroupMode.entries.forEach { Pill(stringResource(it.title), isChosen = it == state.mode, isUnderRemote = it == state.mode && position.focus == GroupsFocus.MODE, level) }
                Text(
                    stringResource(state.mode.about), Modifier.padding(start = 10.dp), color = CadranColors.TextSecondary, style = cadranText(11.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (content != null && content.groups.isEmpty()) {
                Text(stringResource(Res.string.list_empty), Modifier.padding(top = 10.dp), color = CadranColors.TextSecondary, style = cadranText(13.sp))
            } else if (content != null) {
                Row(Modifier.padding(top = 4.dp).weight(1f), Arrangement.spacedBy(14.dp)) {
                    Lines(content.groups.size, position.group ?: 0, GROUP_HEIGHT * heightScale, Modifier.width(if (inset == null) 250.dp else 190.dp), keys.takeIf { position.focus == GroupsFocus.GROUPS }, isHeldToo = state.mode == GroupMode.PROVIDER) { index, line ->
                        val its = content.groups[index]
                        val mark = when {
                            index != position.group -> LineMark.NONE
                            position.focus == GroupsFocus.GROUPS -> LineMark.FOCUSED
                            else -> LineMark.SELECTED
                        }
                        Line(EntryText(its.title(), LocalFormats.current.number(its.channels.size)), mark, level, line)
                    }
                    Lines(group?.row?.entries?.size ?: 0, position.entry ?: 0, ENTRY_HEIGHT * heightScale, Modifier.weight(1f), keys.takeIf { position.focus == GroupsFocus.ENTRIES }) { index, line ->
                        val its = checkNotNull(group)
                        Line(entryText(its, its.row.entries[index], lists, origins), if (index == position.entry) LineMark.FOCUSED else LineMark.NONE, level, line)
                    }
                }
            }
        }
        Text(
            stringResource(
                when (position.focus) {
                    GroupsFocus.MODE -> Res.string.groups_help_mode
                    GroupsFocus.GROUPS -> if (state.mode == GroupMode.PROVIDER) Res.string.groups_help_provider else Res.string.groups_help_groups
                    GroupsFocus.ENTRIES -> Res.string.groups_help_entries
                },
            ),
            Modifier.align(Alignment.BottomStart).padding(start = 31.dp, end = 20.dp, bottom = 6.dp),
            color = CadranColors.TextSecondary, style = helpText(), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    GroupsDialogs(ask, lists, origins, source, organizer, notice) { ask = it }
}

private fun KeyEvent.isLong() = nativeKeyEvent.run { eventTime - downTime } >= GestureTiming.DEFAULT_LONG_PRESS_MILLIS

/** Right to left, the arrows go to what they point at. */
private fun groupsKey(key: Key, direction: LayoutDirection): GroupsKey? = when (key) {
    Key.DirectionUp -> GroupsKey.UP
    Key.DirectionDown -> GroupsKey.DOWN
    Key.DirectionLeft -> if (direction == LayoutDirection.Ltr) GroupsKey.LEFT else GroupsKey.RIGHT
    Key.DirectionRight -> if (direction == LayoutDirection.Ltr) GroupsKey.RIGHT else GroupsKey.LEFT
    else -> null
}

/** What a line says: its [title], the [names] of some of its channels after it, what tells its place under it, and its number or how many channels it has. */
internal class EntryText(val title: String, val aside: String, val names: String? = null, val detail: String? = null)

private fun EntryText.spoken() = listOfNotNull(title, aside, detail).joinToString(", ")

@Composable
private fun entryText(group: ShownGroup, entry: ListItem, lists: ChannelLists, origins: Map<Channel, ChannelOrigins>): EntryText {
    val formats = LocalFormats.current
    if (entry is Channel) {
        val channel = lists.channels[entry]
        return EntryText(channel?.name.orEmpty(), channel?.number?.let { formats.number(it) }.orEmpty(), detail = placeText(entry, lists, origins))
    }
    val channels = group.channelsOf(entry)
    val told = remember(channels, origins) { originsOf(channels, origins) { it.country } to originsOf(channels, origins) { it.theme } }
    val detail = listOf(Res.string.hidden_items_country to told.first, Res.string.hidden_items_theme to told.second).filter { it.second.isNotEmpty() }
        .map { (what, from) -> originText(stringResource(what), from) }.joinToString(" · ")
    return EntryText(
        groupTitle(entry as OrderContainer, name = null), formats.number(channels.size),
        names = channels.take(NAMES_SHOWN).mapNotNull { lists.channels[it]?.name }.joinToString(" · "), detail = detail.ifEmpty { null },
    )
}

@Composable
private fun ShownGroup.title(): String = if (container is ProviderGroup) providerGroupTitle(name ?: container.key) else groupTitle(container, name)

/** Those around the [selected] one when they do not all fit; that one is higher where its texts need it. A screen reader has [keys] on them, if any. */
@Composable
private fun Lines(
    count: Int, selected: Int, height: Dp, modifier: Modifier, keys: LineKeys?, isHeldToo: Boolean = false, line: @Composable (index: Int, Modifier) -> Unit,
) = BoxWithConstraints(modifier.fillMaxHeight()) {
    val shown = ((maxHeight + GAP) / (height + GAP)).toInt().coerceAtLeast(1)
    val window = windowOf(count, selected, shown)
    LinesAround(selected - window.first, GAP) { for (index in window) {
        val place = if (index == selected) Modifier.heightIn(min = height) else Modifier.height(height)
        line(index, if (keys != null) place.semantics { actOn(keys, index - selected, isHeldToo) } else place)
    } }
}

@Composable
private fun Line(text: EntryText, mark: LineMark, level: RenderLevel, modifier: Modifier) {
    val lines = if (mark == LineMark.NONE) 1 else WHOLE_LINES
    val colors = cadranFocusColors()
    val isFocused = mark == LineMark.FOCUSED
    val faint = if (isFocused) colors.focusedContent else CadranColors.TextSecondary
    val container = when (mark) {
        LineMark.FOCUSED -> colors.focusedContainer
        LineMark.SELECTED -> CadranColors.SurfaceActive
        else -> null
    }
    Row(
        modifier
            .fillMaxWidth()
            .then(if (container != null) Modifier.background(container, cornerOf(level)) else Modifier)
            .then(if (isFocused) Modifier.testTag(GROUPS_CURSOR_TAG) else Modifier)
            .semantics(mergeDescendants = true) { selected = mark != LineMark.NONE }
            .padding(horizontal = 9.dp, vertical = if (mark == LineMark.NONE) 0.dp else 3.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val color = when (mark) {
                    LineMark.FOCUSED -> colors.focusedContent
                    LineMark.SELECTED -> MaterialTheme.colorScheme.primary
                    else -> CadranColors.TagText
                }
                Text(text.title, color = color, style = cadranText(12.5.sp).copy(fontWeight = FontWeight.Bold), maxLines = lines, overflow = TextOverflow.Ellipsis)
                text.names?.let { Text(it, color = faint, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            text.detail?.let { Text(it, color = faint, style = cadranText(9.5.sp), maxLines = lines, overflow = TextOverflow.Ellipsis) }
        }
        Text(text.aside, color = faint, style = cadranText(11.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

@Composable
private fun Pill(title: String, isChosen: Boolean, isUnderRemote: Boolean, level: RenderLevel) {
    val colors = cadranFocusColors()
    val shape = cornerOf(level)
    val accent = MaterialTheme.colorScheme.primary
    Text(
        title,
        Modifier
            .then(if (isUnderRemote) Modifier.testTag(GROUPS_CURSOR_TAG).background(colors.focusedContainer, shape) else Modifier)
            .border(1.dp, if (isChosen) accent else CadranColors.HairlineStrong, shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = if (isUnderRemote) colors.focusedContent else if (isChosen) accent else CadranColors.TagText,
        style = cadranText(12.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1,
    )
}

private fun cornerOf(level: RenderLevel) = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax)

private val GroupMode.title: StringResource
    get() = when (this) {
        GroupMode.PROVIDER -> Res.string.groups_mode_provider
        GroupMode.COUNTRY -> Res.string.groups_mode_country
        GroupMode.GLOBAL -> Res.string.groups_mode_global
    }

private val GroupMode.about: StringResource
    get() = when (this) {
        GroupMode.PROVIDER -> Res.string.groups_about_provider
        GroupMode.COUNTRY -> Res.string.groups_about_country
        GroupMode.GLOBAL -> Res.string.groups_about_global
    }

private val GROUP_HEIGHT = 30.dp
private val ENTRY_HEIGHT = 40.dp
private val GAP = 2.dp

/** Enough for the longest texts, on a selected line. */
private const val WHOLE_LINES = 4

/** More would not fit on a line. */
private const val NAMES_SHOWN = 12

internal const val GROUPS_TAG = "groups"

/** On what the remote is on. */
internal const val GROUPS_CURSOR_TAG = "groups-cursor"
