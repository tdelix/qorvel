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
import io.github.zimbrel.qorvel.core.epg.VariantReason
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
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
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** What someone said several sources have in common, the [variants]. [sources] are their names, by their identifiers. */
class SameChannels(val variants: List<ChannelVariant>, val sources: Map<String, String>)

/** What the user answers of the channels of several sources, for every profile; [name] is what the answer is told with once it is written. */
sealed interface SameGesture<out C : Any> : OrganizeGesture<C> {
    val name: String

    /** Asks whether [channel] is the one of the other sources, or to separate it: it writes nothing itself. */
    data class Ask<C : Any>(val channel: C) : SameGesture<C> {
        override val name get() = ""
    }

    data class Take(val channels: List<Channel>, override val name: String) : SameGesture<Nothing>
    data class Refuse(val channels: List<Channel>, override val name: String) : SameGesture<Nothing>

    /** Takes [channel] out of the variant with the identifier [variant]. */
    data class Separate(val variant: String, val channel: Channel, override val name: String) : SameGesture<Nothing>
}

/** What to say of it once it is written, null for nothing. */
internal fun SameGesture<*>.said(): Said? = when (this) {
    is SameGesture.Ask -> null
    is SameGesture.Take -> Said(Res.string.same_taken, listOf(name))
    is SameGesture.Refuse -> Said(Res.string.same_refused, listOf(name))
    is SameGesture.Separate -> Said(Res.string.same_separated, listOf(name))
}

/**
 * [channel] of the source called [source]. [line] is where the list has it and [name] its name there, both null for one that is not in it: hidden, gone, or kept from the
 * profile, of which nothing more is told.
 */
internal data class SameMember(val channel: Channel, val source: String, val line: Channel?, val name: String?, val isAccepted: Boolean) {
    val label: String get() = "$name ($source)"
}

/** Channels of several sources that are one: [variant] is its identifier once someone said so, null while it is to confirm, for the reason of [isByGuide]. */
internal data class SameChannel(val members: List<SameMember>, val variant: String?, val isByGuide: Boolean = false) {
    val name: String get() = members.firstNotNullOf { it.name }
    val shown: List<SameMember> get() = members.filter { it.name != null }
}

/** What there is to answer first, then what was accepted, by the names the list gives them. [isSearching] until what there is to answer is known. */
internal class SameList(val items: List<SameChannel>, val isSearching: Boolean = false) {
    private val byLine: Map<Channel, SameChannel> = buildMap { items.forEach { its -> its.members.forEach { member -> member.line?.let { if (it !in this) put(it, its) } } } }

    /** How many are to be confirmed, null until it is known. */
    val asked: Int? = if (isSearching) null else items.count { it.variant == null }

    /** What there is to say of the line of [channel], a question coming before what is known. */
    fun of(channel: Channel): SameChannel? = byLine[channel]

    /** The other sources the line of [channel] may be of, or is, even where it does not show there: it can still be separated. Null without any. */
    fun othersOf(channel: Channel): String? = of(channel)?.let { same ->
        val others = same.members.filter { it.line != channel && (same.variant != null || it.name != null) }
        others.filter { same.variant != null || !it.isAccepted }.ifEmpty { others }.map { it.source }.distinct().joinToString(", ").ifEmpty { null }
    }
}

/** As a profile whose list has [lines] may be told of them and of the [proposals], null while they are looked for: what it does not show has no name here. */
internal fun SameChannels.shownIn(lines: Map<Channel, EffectiveChannel>, proposals: List<VariantProposal>?): SameList {
    if (sources.size < 2 || (variants.isEmpty() && proposals.isNullOrEmpty())) return SameList(emptyList(), isSearching = proposals == null)
    val lineOf = HashMap<Channel, Channel>()
    lines.forEach { (line, its) -> its.variants.forEach { lineOf[it.channel] = line } }
    fun members(channels: List<Channel>, accepted: (Channel) -> Boolean) = channels.mapNotNull { channel ->
        val line = channel.takeIf { it in lines } ?: lineOf[channel]
        sources[channel.sourceId]?.let { SameMember(channel, it, line, line?.let(lines::getValue)?.name, accepted(channel)) }
    }
    val asked = proposals.orEmpty()
        // Accepted since they were looked for.
        .filterNot { proposal -> variants.any { it.channels.containsAll(proposal.channels) } }
        .map { SameChannel(members(it.channels, it.accepted::contains), variant = null, isByGuide = it.reason == VariantReason.GUIDE) }
        .filter { its -> its.members.size > 1 && its.members.all { it.isAccepted || it.name != null } && its.shown.isNotEmpty() }
    val accepted = variants.map { SameChannel(members(it.channels) { true }, it.id) }.filter { it.members.size > 1 && it.shown.isNotEmpty() }
    return SameList(asked + accepted, isSearching = proposals == null)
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
internal fun SameDialog(same: SameChannel, onAnswer: (SameGesture<Nothing>) -> Unit, onCancel: () -> Unit) = CadranDialog(onCancel) {
    val first = remember { FocusRequester() }
    val isAsked = same.variant == null
    Text(stringResource(if (isAsked) Res.string.same_ask else Res.string.same_grouped_ask), style = MaterialTheme.typography.titleLarge)
    Text(
        same.members.map { if (it.name == null) stringResource(Res.string.same_not_shown, it.source) else it.label }.joinToString("\n"),
        style = MaterialTheme.typography.titleMedium,
    )
    Text(stringResource(if (isAsked) Res.string.same_ask_message else Res.string.same_grouped_message), style = MaterialTheme.typography.bodyLarge)
    if (same.variant == null) {
        Button({ onAnswer(SameGesture.Take(same.members.map { it.channel }, same.name)) }, Modifier.focusRequester(first), colors = cadranButtonColors()) { Text(stringResource(Res.string.same_take)) }
        Button({ onAnswer(SameGesture.Refuse(same.members.map { it.channel }, same.name)) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.renames_refuse)) }
    } else {
        // Of two, either leaves the other alone.
        val leaving = if (same.members.size == 2) same.members.takeLast(1) else same.members
        leaving.forEachIndexed { index, member ->
            Button({ onAnswer(SameGesture.Separate(same.variant, member.channel, same.name)) }, if (index == 0) Modifier.focusRequester(first) else Modifier, colors = cadranButtonColors()) {
                Text(if (leaving.size == 1) stringResource(Res.string.same_separate) else stringResource(Res.string.same_separate_of, member.source))
            }
        }
    }
    Button(onCancel, colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
    LaunchedEffect(Unit) { first.requestFocus() }
}
