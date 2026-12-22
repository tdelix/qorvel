package io.github.zimbrel.qorvel.tv.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.LevelProposal
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.level_proposal_accept
import io.github.zimbrel.qorvel.resources.level_proposal_message
import io.github.zimbrel.qorvel.resources.level_proposal_refuse
import io.github.zimbrel.qorvel.resources.level_proposal_title
import io.github.zimbrel.qorvel.resources.settings_level_light
import io.github.zimbrel.qorvel.resources.settings_level_rich
import io.github.zimbrel.qorvel.resources.settings_level_standard
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Asks whether to take the interface to a lighter level, when the app saw it stutter. Never over what plays ([isPlaying], which also
 * stops the measure), nor over another window ([isCovered]): it waits, as asked, until they are gone. Back is a refusal.
 */
@Composable
internal fun LevelProposalHost(graph: AppGraph, isPlaying: Boolean, isCovered: Boolean) {
    LaunchedEffect(graph) { graph.followLevelProposals() }
    LaunchedEffect(graph, isPlaying) {
        graph.levelProposals.setPlaying(isPlaying)
    }
    val proposal by graph.levelProposals.proposal.collectAsState(null)
    proposal?.takeUnless { isPlaying || isCovered }?.let { LevelProposalDialog(it, onAccept = graph::acceptLevelProposal, onRefuse = graph::refuseLevelProposal) }
}

@Composable
internal fun LevelProposalDialog(proposal: LevelProposal, onAccept: () -> Unit, onRefuse: () -> Unit) = CadranDialog(onRefuse, Modifier.testTag(LEVEL_PROPOSAL_TAG)) {
    val refuse = remember { FocusRequester() }
    Text(stringResource(Res.string.level_proposal_title), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge)
    Text(stringResource(Res.string.level_proposal_message, stringResource(proposal.from.named()), stringResource(proposal.to.named())), style = MaterialTheme.typography.bodyLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // Nothing is above or under them: measured from a button, the screen under the window would be.
        val within = Modifier.focusProperties {
            up = FocusRequester.Cancel
            down = FocusRequester.Cancel
        }
        // The remote starts on the refusal: a press meant for the screen under must not change the level.
        Button(onRefuse, within.focusRequester(refuse), colors = cadranButtonColors()) { Text(stringResource(Res.string.level_proposal_refuse)) }
        Button(onAccept, within, colors = cadranButtonColors()) { Text(stringResource(Res.string.level_proposal_accept, stringResource(proposal.to.named()))) }
    }
    LaunchedEffect(Unit) { refuse.requestFocus() }
}

private fun RenderLevel.named(): StringResource = when (this) {
    RenderLevel.LIGHT -> Res.string.settings_level_light
    RenderLevel.STANDARD -> Res.string.settings_level_standard
    RenderLevel.RICH -> Res.string.settings_level_rich
}

internal const val LEVEL_PROPOSAL_TAG = "level-proposal"
