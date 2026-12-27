package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.epg.VariantProposal
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.renames_refuse
import io.github.zimbrel.qorvel.resources.same_ask
import io.github.zimbrel.qorvel.resources.same_ask_message
import io.github.zimbrel.qorvel.resources.same_grouped_ask
import io.github.zimbrel.qorvel.resources.same_grouped_message
import io.github.zimbrel.qorvel.resources.same_not_shown
import io.github.zimbrel.qorvel.resources.same_refused
import io.github.zimbrel.qorvel.resources.same_separate
import io.github.zimbrel.qorvel.resources.same_separate_of
import io.github.zimbrel.qorvel.resources.same_separated
import io.github.zimbrel.qorvel.resources.same_take
import io.github.zimbrel.qorvel.resources.same_taken
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** What to say of it once it is written, null for nothing. */
internal fun SameGesture<*>.said(): Said? = when (this) {
    is SameGesture.Ask -> null
    is SameGesture.Take -> Said(Res.string.same_taken, listOf(name))
    is SameGesture.Refuse -> Said(Res.string.same_refused, listOf(name))
    is SameGesture.Separate -> Said(Res.string.same_separated, listOf(name))
}

/** What [organizer] has of them as the profile whose list has [lines] may be told, null until it is known: what there is to propose is looked for while [isSearching] alone, and kept after. */
@Composable
internal fun rememberSameList(organizer: ListOrganizer, lines: Map<Channel, EffectiveChannel>, isSearching: Boolean): State<SameList?> {
    val same by organizer.same.collectAsState(null)
    val proposals by produceState<List<VariantProposal>?>(null, organizer, isSearching) { if (isSearching) organizer.proposals.collect { value = it } }
    val its = same
    val proposed = proposals
    // As many lines as the list has.
    return produceState<SameList?>(null, its, proposed, lines) { value = its?.let { withContext(Dispatchers.Default) { it.shownIn(lines, proposed) } } }
}

/** Asks whether [same] is one channel, or which of its channels to separate; [onAnswer] is given what to write. */
@Composable
internal fun SameDialog(same: SameChannel, onAnswer: (SameGesture<Nothing>) -> Unit, onCancel: () -> Unit) {
    val variant = same.variant
    val isAsked = variant == null
    val title = stringResource(if (isAsked) Res.string.same_ask else Res.string.same_grouped_ask)
    val members = same.members.map { if (it.name == null) stringResource(Res.string.same_not_shown, it.source) else it.label }
    val message = stringResource(if (isAsked) Res.string.same_ask_message else Res.string.same_grouped_message)
    CadranDialog(onCancel, Modifier.asking(title, members.joinToString(", "), message)) {
        val cancel = remember { FocusRequester() }
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(members.joinToString("\n"), style = MaterialTheme.typography.titleMedium)
        Text(message, style = MaterialTheme.typography.bodyLarge)
        if (variant == null) {
            Button({ onAnswer(SameGesture.Take(same.members.map { it.channel }, same.name)) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.same_take)) }
            Button({ onAnswer(SameGesture.Refuse(same.members.map { it.channel }, same.name)) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.renames_refuse)) }
        } else {
            // Of two, either leaves the other alone.
            val leaving = if (same.members.size == 2) same.members.takeLast(1) else same.members
            leaving.forEach { member ->
                Button({ onAnswer(SameGesture.Separate(variant, member.channel, same.name)) }, colors = cadranButtonColors()) {
                    Text(if (leaving.size == 1) stringResource(Res.string.same_separate) else stringResource(Res.string.same_separate_of, member.source))
                }
            }
        }
        // First under the remote: an OK too many answers nothing.
        Button(onCancel, Modifier.focusRequester(cancel), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }
}
