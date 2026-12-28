package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.hidden_items_channel
import io.github.zimbrel.qorvel.resources.hidden_items_group
import io.github.zimbrel.qorvel.resources.renames_ask
import io.github.zimbrel.qorvel.resources.renames_ask_message
import io.github.zimbrel.qorvel.resources.renames_became
import io.github.zimbrel.qorvel.resources.renames_none
import io.github.zimbrel.qorvel.resources.renames_open
import io.github.zimbrel.qorvel.resources.renames_refuse
import io.github.zimbrel.qorvel.resources.renames_refused
import io.github.zimbrel.qorvel.resources.renames_same_channels
import io.github.zimbrel.qorvel.resources.renames_same_logo
import io.github.zimbrel.qorvel.resources.renames_same_name
import io.github.zimbrel.qorvel.resources.renames_same_stream
import io.github.zimbrel.qorvel.resources.renames_take
import io.github.zimbrel.qorvel.resources.renames_taken
import io.github.zimbrel.qorvel.resources.renames_title
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.PanelLine
import io.github.zimbrel.qorvel.tv.organize.PanelLines
import io.github.zimbrel.qorvel.tv.organize.TALL_LINE_HEIGHT
import io.github.zimbrel.qorvel.tv.organize.spoken
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import org.jetbrains.compose.resources.stringResource

/**
 * The channels and the groups that a provider probably renamed, over the settings: OK on one asks whether it did. Nothing changes before
 * the answer, which is for every profile: from that of a child it takes the PIN.
 */
@Composable
internal fun RenamesSetting(
    renames: List<RenameProposal>,
    organizer: ListOrganizer,
    level: RenderLevel,
    heightScale: Float,
    notice: ListNotice,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val write = rememberGestures(organizer, notice, asksEachTime = true)
    var asked by remember { mutableStateOf<RenameProposal?>(null) }
    val none = stringResource(Res.string.renames_none)
    val lines = renames.map { it.line() }
    SettingPanel(renames, id = { it.gone }, notice, onOk = { asked = it }, onClose, spoken = { lines.getOrNull(it)?.spoken() ?: none }) {
        PanelLines(
            stringResource(Res.string.renames_title), lines.size, { lines.getOrNull(it) }, none, it, level, heightScale, asideWidth = 50.dp, modifier.width(440.dp).testTag(RENAMES_TAG),
            TALL_LINE_HEIGHT,
        )
    }
    asked?.let { proposal ->
        RenameDialog(
            proposal,
            onTake = {
                asked = null
                write(OrganizeGesture.TakeRenamed(proposal.gone, proposal.new), Said(Res.string.renames_taken, listOf(proposal.newName, proposal.goneName)))
            },
            onRefuse = {
                asked = null
                write(OrganizeGesture.RefuseRenamed(proposal.gone, proposal.new), Said(Res.string.renames_refused, listOf(proposal.newName, proposal.goneName)))
            },
            onCancel = { asked = null },
        )
    }
}

@Composable
private fun RenameProposal.line(): PanelLine {
    val why = reasons.map { it.title(isChannel = gone is Channel) }
    return PanelLine(
        stringResource(if (gone is Channel) Res.string.hidden_items_channel else Res.string.hidden_items_group), goneName,
        (listOf(stringResource(Res.string.renames_became, newName)) + why).joinToString(" · "), stringResource(Res.string.renames_open),
    )
}

@Composable
private fun SameChannelReason.title(isChannel: Boolean) = stringResource(
    when (this) {
        SameChannelReason.STREAM -> if (isChannel) Res.string.renames_same_stream else Res.string.renames_same_channels
        SameChannelReason.NAME -> Res.string.renames_same_name
        SameChannelReason.LOGO -> Res.string.renames_same_logo
    },
)

@Composable
private fun RenameDialog(proposal: RenameProposal, onTake: () -> Unit, onRefuse: () -> Unit, onCancel: () -> Unit) = CadranDialog(
    onCancel, Modifier.asking(stringResource(Res.string.renames_ask, proposal.goneName, proposal.newName), stringResource(Res.string.renames_ask_message)),
) {
    val cancel = remember { FocusRequester() }
    Text(stringResource(Res.string.renames_ask, proposal.goneName, proposal.newName), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(Res.string.renames_ask_message), style = MaterialTheme.typography.bodyLarge)
    Button(onTake, colors = cadranButtonColors()) { Text(stringResource(Res.string.renames_take)) }
    Button(onRefuse, colors = cadranButtonColors()) { Text(stringResource(Res.string.renames_refuse)) }
    Button(onCancel, Modifier.focusRequester(cancel), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
    LaunchedEffect(Unit) { cancel.requestFocus() }
}

internal const val RENAMES_TAG = "renames"
