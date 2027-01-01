package io.github.zimbrel.qorvel.ui.renames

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.hidden_items_channel
import io.github.zimbrel.qorvel.resources.hidden_items_group
import io.github.zimbrel.qorvel.resources.renames_about
import io.github.zimbrel.qorvel.resources.renames_ask
import io.github.zimbrel.qorvel.resources.renames_ask_message
import io.github.zimbrel.qorvel.resources.renames_became
import io.github.zimbrel.qorvel.resources.renames_none
import io.github.zimbrel.qorvel.resources.renames_refuse
import io.github.zimbrel.qorvel.resources.renames_same_channels
import io.github.zimbrel.qorvel.resources.renames_same_logo
import io.github.zimbrel.qorvel.resources.renames_same_name
import io.github.zimbrel.qorvel.resources.renames_same_stream
import io.github.zimbrel.qorvel.resources.renames_take
import io.github.zimbrel.qorvel.resources.renames_title
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.EditTold
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.Named
import io.github.zimbrel.qorvel.ui.live.PinAsked
import io.github.zimbrel.qorvel.ui.live.Sheet
import io.github.zimbrel.qorvel.ui.live.SheetPanel
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.providerName
import org.jetbrains.compose.resources.stringResource

/**
 * The channels and the groups that a provider probably renamed, null until they are read: a touch on one asks whether it did. Nothing changes
 * before the answer, which is for every profile: from that of a child it takes the PIN, each time.
 */
@Composable
internal fun RenamesPage(renames: List<RenameProposal>?, editing: ListEditing, onClose: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize()) {
    var asked by remember { mutableStateOf<RenameProposal?>(null) }
    // Whoever comes back may not be the one who was asked.
    OnDeparture { asked = null }
    PinAsked(editing)
    RenamesList(renames, { asked = it }, onClose, Modifier.weight(1f))
    asked?.let { its ->
        Sheet({ asked = null }) { m ->
            RenameSheet(its, onAnswer = { gesture -> asked = null; editing.edits.make(gesture, Named(channel = its.newName, former = its.goneName)) }, onCancel = { asked = null }, m)
        }
    }
    EditTold(editing.edits)
}

@Composable
internal fun RenamesList(renames: List<RenameProposal>?, onOpen: (RenameProposal) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize()) {
    Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClose), Alignment.CenterStart) { BackLabel() }
    BasicText(
        stringResource(Res.string.renames_title), Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = text(22, CadranColors.Text, FontWeight.ExtraBold),
    )
    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
        item { BasicText(stringResource(Res.string.renames_about), Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), style = text(13, CadranColors.TextSecondary)) }
        if (renames?.isEmpty() == true) item { BasicText(stringResource(Res.string.renames_none), Modifier.padding(16.dp), style = text(15, CadranColors.TextSecondary)) }
        items(renames.orEmpty(), key = { it.gone.encode() }) { Line(it) { onOpen(it) } }
    }
}

@Composable
private fun Line(proposal: RenameProposal, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 16.dp, vertical = 6.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    val isChannel = proposal.gone is Channel
    Column(Modifier.weight(1f)) {
        BasicText(proposal.goneName, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
        BasicText(stringResource(Res.string.renames_became, providerName(proposal.newName)), style = text(14, CadranColors.Text))
        val kind = stringResource(if (isChannel) Res.string.hidden_items_channel else Res.string.hidden_items_group)
        BasicText((listOf(kind) + proposal.reasons.map { it.title(isChannel) }).joinToString(" · "), style = text(13, CadranColors.TextSecondary))
    }
    SignImage(Sign.NEXT, CadranColors.TextSecondary, 18.sp)
}

@Composable
private fun SameChannelReason.title(isChannel: Boolean) = stringResource(
    when (this) {
        SameChannelReason.STREAM -> if (isChannel) Res.string.renames_same_stream else Res.string.renames_same_channels
        SameChannelReason.NAME -> Res.string.renames_same_name
        SameChannelReason.LOGO -> Res.string.renames_same_logo
    },
)

/** Asks whether [proposal] is right; [onAnswer] is given what to write. */
@Composable
internal fun RenameSheet(proposal: RenameProposal, onAnswer: (OrganizeGesture<Nothing>) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) =
    SheetPanel(stringResource(Res.string.renames_ask, providerName(proposal.goneName), providerName(proposal.newName)), modifier) {
        BasicText(stringResource(Res.string.renames_ask_message), style = text(15, CadranColors.TextSecondary))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GuideButton(stringResource(Res.string.renames_take), isMain = true) { onAnswer(OrganizeGesture.TakeRenamed(proposal.gone, proposal.new)) }
            GuideButton(stringResource(Res.string.renames_refuse), isMain = false) { onAnswer(OrganizeGesture.RefuseRenamed(proposal.gone, proposal.new)) }
            GuideButton(stringResource(Res.string.ask_cancel), isMain = false, onCancel)
        }
    }
