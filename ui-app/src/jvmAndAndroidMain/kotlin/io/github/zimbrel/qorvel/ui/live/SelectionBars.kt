package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.hidden_items_group
import io.github.zimbrel.qorvel.resources.list_favourites
import io.github.zimbrel.qorvel.resources.menu_add_favourite
import io.github.zimbrel.qorvel.resources.menu_add_to_group
import io.github.zimbrel.qorvel.resources.menu_remove_favourite
import io.github.zimbrel.qorvel.resources.menu_remove_recent
import io.github.zimbrel.qorvel.resources.selection_add_to_group
import io.github.zimbrel.qorvel.resources.selection_end
import io.github.zimbrel.qorvel.resources.selection_hide
import io.github.zimbrel.qorvel.resources.selection_move
import io.github.zimbrel.qorvel.resources.selection_move_short
import io.github.zimbrel.qorvel.resources.selection_new_group
import io.github.zimbrel.qorvel.resources.selection_remove_from_group
import io.github.zimbrel.qorvel.resources.selection_tick_all_items
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import io.github.zimbrel.qorvel.ui.providerName
import org.jetbrains.compose.resources.stringResource

/**
 * Whether the list has the whole of the window while channels are ticked or moved: a phone on its side has no height for the picture too, nor
 * does an upright one whose texts are large. What plays goes on.
 */
@Composable
internal fun leavesNoRoomForThePicture(size: WindowSizeClass): Boolean {
    if (size.height == HeightClass.SHORT) return true
    val density = LocalDensity.current
    return size.width != WidthClass.EXPANDED && LocalWindowInfo.current.containerSize.height / density.density / density.fontScale < ROOM_FOR_THE_PICTURE
}

/** In dp, the texts being of their usual size. */
private const val ROOM_FOR_THE_PICTURE = 600f

/** Asks for [gesture] on all that is ticked or moved in this list, which stays as it is until that is done. */
internal fun HeldChannelList.ask(edits: ListEdits, gesture: OrganizeGesture<Channel>, named: Named) {
    if (edits.isWriting.value) return
    asked = gesture
    edits.make(gesture, named)
}

/** Ends the mode once what was asked for is done. */
@Composable
internal fun ArrangingEnds(held: HeldChannelList, edits: ListEdits) {
    val told by edits.told.collectAsState()
    LaunchedEffect(told) { told?.let(held::onTold) }
}

/** How many [channels] and [groups] are ticked, whether something can be done to all of them, and the way out. */
@Composable
internal fun SelectionHeader(channels: Int, groups: Int, hasActions: Boolean, onEnd: () -> Unit) =
    ArrangingHeader(stringResource(Res.string.selection_end), onEnd, tickedText(channels, groups, hasActions))

/** What a mode of the list is about, [words], told as it changes, beside the way out of it. */
@Composable
internal fun ArrangingHeader(closeLabel: String, onClose: () -> Unit, words: String, more: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).background(CadranColors.Banner).padding(horizontal = 4.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = closeLabel }, Alignment.Center) {
        SignImage(Sign.CLEAR, CadranColors.Text, 22.sp)
    }
    BasicText(
        words, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 3, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f).padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
    more()
}

/**
 * The actions on what is [ticked] of [groups], and on the groups that are, the group with the key [open] being open: those that do not hold for all of it are dimmed. [onMove]
 * is for the viewer to say where to.
 */
@Composable
internal fun SelectionFooter(held: HeldChannelList, selection: ListSelection, ticked: List<LiveChannel>, groups: List<LiveGroup>, open: String?, edits: ListEdits, onMove: () -> Unit) {
    val offered = remember(selection, groups, open) { selection.actions(groups, open) }
    val group = remember(selection, groups) { selection.groupsIn(groups).singleOrNull() }
    val isWriting by edits.isWriting.collectAsState()
    var choosesGroup by remember { mutableStateOf(false) }
    val named = Named(channel = ticked.singleOrNull()?.name, group = group?.name)
    fun does(action: SelectionAction, named: Named) { selection.gesture(action, groups, open)?.let { held.ask(edits, it, named) } }
    val leavesFavourites = SelectionAction.REMOVE_FAVOURITES in offered
    fun isOffered(action: SelectionAction) = action in offered && !isWriting
    ActionBar(
        BarAction(Sign.HIDE, stringResource(Res.string.selection_hide), stringResource(Res.string.selection_hide), isOffered(SelectionAction.HIDE)) { does(SelectionAction.HIDE, named) },
        BarAction(Sign.MOVE, stringResource(Res.string.selection_move_short), stringResource(Res.string.selection_move), isOffered(SelectionAction.MOVE), onClick = onMove),
        BarAction(Sign.GROUP, stringResource(Res.string.hidden_items_group), stringResource(Res.string.selection_add_to_group), isOffered(SelectionAction.ADD_TO_GROUP)) { choosesGroup = true },
        BarAction(
            Sign.FAVOURITE, stringResource(Res.string.list_favourites), stringResource(if (leavesFavourites) Res.string.menu_remove_favourite else Res.string.menu_add_favourite),
            isOffered(SelectionAction.ADD_FAVOURITES) || isOffered(SelectionAction.REMOVE_FAVOURITES), isOn = leavesFavourites,
        ) { does(if (leavesFavourites) SelectionAction.REMOVE_FAVOURITES else SelectionAction.ADD_FAVOURITES, named) },
    )
    // What was ticked may be gone from the list meanwhile.
    if (choosesGroup && SelectionAction.ADD_TO_GROUP in offered) MenuSheet({ choosesGroup = false }) { modifier ->
        val here = groups.firstOrNull { it.key == open }
        GroupChoice(
            selection.groupsToJoin(groups),
            onJoin = { group -> choosesGroup = false; held.ask(edits, selection.joining(group, groups), named.copy(group = group.name)) },
            onNew = { choosesGroup = false; held.ask(edits, selection.newGroup(groups), named) },
            onLeave = LEAVING.keys.firstOrNull { it in offered }?.let { leaving ->
                stringResource(LEAVING.getValue(leaving)) to { choosesGroup = false; does(leaving, named.copy(group = here?.name)) }
            },
            modifier,
        )
    }
}

/** What takes them out of the group that is open: one of the viewer, or that of the channels watched last. */
private val LEAVING = mapOf(SelectionAction.REMOVE_FROM_GROUP to Res.string.selection_remove_from_group, SelectionAction.REMOVE_FROM_RECENT to Res.string.menu_remove_recent)

/** The groups of the viewer that what is ticked can join, a new one, and [onLeave], in its words, the way out of the one that is open. */
@Composable
internal fun GroupChoice(groups: List<LiveGroup>, onJoin: (LiveGroup) -> Unit, onNew: () -> Unit, onLeave: Pair<String, () -> Unit>?, modifier: Modifier = Modifier) = MenuPanel(
    stringResource(Res.string.selection_add_to_group),
    groups.map { group -> stringResource(Res.string.menu_add_to_group, providerName(group.title())) to { onJoin(group) } } +
        listOfNotNull(stringResource(Res.string.selection_new_group) to onNew, onLeave),
    modifier,
)

/** The line that ticks all of the group it is in, or unticks them once they all are. */
@Composable
internal fun TickAll(isTicked: Boolean, onToggle: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(isTicked, role = Role.Checkbox) { onToggle() }.padding(horizontal = 16.dp, vertical = 6.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Tick(isTicked)
    BasicText(stringResource(Res.string.selection_tick_all_items), style = text(15, CadranColors.TextSecondary, FontWeight.Bold))
}

/** The box that ticks the group [title] itself, beside the line that opens it. */
@Composable
internal fun TickGroup(title: String, isTicked: Boolean, onToggle: () -> Unit) = Box(
    Modifier.fillMaxHeight().heightIn(min = 52.dp).toggleable(isTicked, role = Role.Checkbox) { onToggle() }.semantics { contentDescription = title }.padding(start = 16.dp, end = 12.dp),
    Alignment.Center,
) { Tick(isTicked) }

/** The box of a line, whose own words say whether it is ticked. */
@Composable
internal fun Tick(isTicked: Boolean) =
    SignImage(if (isTicked) Sign.TICKED else Sign.UNTICKED, if (isTicked) LocalUiAppColors.current.accent else CadranColors.TextSecondary, 24.sp)

/** A button of a bar: its [sign], the short [label] under it, and what it does, [said] by the screen reader. */
internal class BarAction(val sign: Sign, val label: String?, val said: String, val isOffered: Boolean, val isOn: Boolean = false, val onClick: () -> Unit)

/** The [actions] under the list, as wide one as the other. One that is not offered now keeps its place, and the focus of a keyboard. */
@Composable
internal fun ActionBar(vararg actions: BarAction) = Row(Modifier.fillMaxWidth().background(CadranColors.Surface)) {
    actions.forEach { action ->
        val color = when {
            !action.isOffered -> CadranColors.TextSecondary.copy(alpha = 0.45f)
            action.isOn -> LocalUiAppColors.current.accent
            else -> CadranColors.Text
        }
        Column(
            Modifier.weight(1f).heightIn(min = 56.dp).clickable(role = Role.Button) { if (action.isOffered) action.onClick() }
                .semantics { contentDescription = action.said; if (!action.isOffered) disabled() }.padding(horizontal = 4.dp, vertical = 6.dp),
            Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            SignImage(action.sign, color, 22.sp)
            action.label?.let {
                BasicText(
                    it, style = text(12, color, FontWeight.Bold, TextAlign.Center), maxLines = 1,
                    // Smaller rather than cut, as the names of the menu are.
                    autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
                    modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                )
            }
        }
    }
}
