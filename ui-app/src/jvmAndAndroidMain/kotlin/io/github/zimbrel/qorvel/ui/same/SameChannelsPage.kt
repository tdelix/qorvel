package io.github.zimbrel.qorvel.ui.same

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.renames_refuse
import io.github.zimbrel.qorvel.resources.renames_same_name
import io.github.zimbrel.qorvel.resources.same_about
import io.github.zimbrel.qorvel.resources.same_ask
import io.github.zimbrel.qorvel.resources.same_ask_message
import io.github.zimbrel.qorvel.resources.same_by_guide
import io.github.zimbrel.qorvel.resources.same_grouped
import io.github.zimbrel.qorvel.resources.same_grouped_ask
import io.github.zimbrel.qorvel.resources.same_grouped_message
import io.github.zimbrel.qorvel.resources.same_none
import io.github.zimbrel.qorvel.resources.same_not_shown
import io.github.zimbrel.qorvel.resources.same_separate
import io.github.zimbrel.qorvel.resources.same_separate_of
import io.github.zimbrel.qorvel.resources.same_take
import io.github.zimbrel.qorvel.resources.same_title
import io.github.zimbrel.qorvel.resources.same_to_confirm
import io.github.zimbrel.qorvel.resources.settings_update_searching
import io.github.zimbrel.qorvel.tv.organize.SameChannel
import io.github.zimbrel.qorvel.tv.organize.SameGesture
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.organize.SameMember
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.EditTold
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.PinAsked
import io.github.zimbrel.qorvel.ui.live.Sheet
import io.github.zimbrel.qorvel.ui.live.SheetPanel
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.providerName
import org.jetbrains.compose.resources.stringResource

/**
 * The channels several sources have in common: those to confirm, then those someone said are the same, which a touch separates. Nothing changes
 * before the answer, which is for every profile: from that of a child it takes the PIN, each time.
 */
@Composable
internal fun SameChannelsPage(same: SameList?, editing: ListEditing, onClose: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize()) {
    var asked by remember { mutableStateOf<SameChannel?>(null) }
    PinAsked(editing)
    SameChannelsList(same ?: SameList(emptyList(), isSearching = true), { asked = it }, onClose, Modifier.weight(1f))
    asked?.let { its -> SameAsked(its, editing) { asked = null } }
    EditTold(editing.edits)
}

@Composable
internal fun SameChannelsList(same: SameList, onOpen: (SameChannel) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize()) {
    Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClose), Alignment.CenterStart) { BackLabel() }
    BasicText(
        stringResource(Res.string.same_title), Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = text(22, CadranColors.Text, FontWeight.ExtraBold),
    )
    val (toConfirm, grouped) = same.items.partition { it.variant == null }
    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
        item { BasicText(stringResource(Res.string.same_about), Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), style = text(13, CadranColors.TextSecondary)) }
        // What was said is there while the rest is looked for.
        if (same.isSearching || same.items.isEmpty()) item {
            BasicText(
                stringResource(if (same.isSearching) Res.string.settings_update_searching else Res.string.same_none),
                Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = text(15, CadranColors.TextSecondary),
            )
        }
        lines(toConfirm, onOpen) { stringResource(Res.string.same_to_confirm) }
        lines(grouped, onOpen) { stringResource(Res.string.same_grouped) }
    }
}

private fun LazyListScope.lines(all: List<SameChannel>, onOpen: (SameChannel) -> Unit, title: @Composable () -> String) {
    if (all.isEmpty()) return
    item { BasicText(title(), Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = text(13, CadranColors.TextSecondary, FontWeight.Bold)) }
    items(all) { same ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onOpen(same) }.padding(horizontal = 16.dp, vertical = 6.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText(same.name, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                val why = if (same.variant != null) null else stringResource(if (same.isByGuide) Res.string.same_by_guide else Res.string.renames_same_name)
                BasicText((same.members.map { it.told() } + listOfNotNull(why)).joinToString(" · "), style = text(13, CadranColors.TextSecondary))
            }
            SignImage(Sign.NEXT, CadranColors.TextSecondary, 18.sp)
        }
    }
}

/** One that the profile is not shown is told by its source alone. */
@Composable
private fun SameMember.told(): String = if (name == null) stringResource(Res.string.same_not_shown, source) else "${providerName(name)} ($source)"

/** [SameSheet] over what [editing] carries out. */
@Composable
internal fun SameAsked(same: SameChannel, editing: ListEditing, onClose: () -> Unit) =
    Sheet(onClose) { SameSheet(same, onAnswer = { gesture -> onClose(); editing.edits.make(gesture) }, onClose, it) }

/** Asks whether [same] is one channel, or which of its channels to separate; [onAnswer] is given what to write. */
@Composable
internal fun SameSheet(same: SameChannel, onAnswer: (SameGesture<Nothing>) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) =
    SheetPanel(stringResource(if (same.variant == null) Res.string.same_ask else Res.string.same_grouped_ask), modifier) {
        same.members.forEach { BasicText(it.told(), style = text(15, CadranColors.Text, FontWeight.Bold)) }
        BasicText(stringResource(if (same.variant == null) Res.string.same_ask_message else Res.string.same_grouped_message), style = text(15, CadranColors.TextSecondary))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val variant = same.variant
            if (variant == null) {
                GuideButton(stringResource(Res.string.same_take), isMain = true) { onAnswer(SameGesture.Take(same.members.map { it.channel }, same.name)) }
                GuideButton(stringResource(Res.string.renames_refuse), isMain = false) { onAnswer(SameGesture.Refuse(same.members.map { it.channel }, same.name)) }
            } else {
                // Of two, either leaves the other alone.
                val leaving = if (same.members.size == 2) same.members.takeLast(1) else same.members
                leaving.forEach { member ->
                    GuideButton(
                        if (leaving.size == 1) stringResource(Res.string.same_separate) else stringResource(Res.string.same_separate_of, member.source), isMain = leaving.size == 1,
                    ) { onAnswer(SameGesture.Separate(variant, member.channel, same.name)) }
                }
            }
            GuideButton(stringResource(Res.string.ask_cancel), isMain = false, onCancel)
        }
    }
