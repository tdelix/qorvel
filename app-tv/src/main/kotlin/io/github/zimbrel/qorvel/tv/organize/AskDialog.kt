package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.ChannelLimits
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.NumberEntry
import io.github.zimbrel.qorvel.core.overlay.PlaylistContent
import io.github.zimbrel.qorvel.core.overlay.PlaylistName
import io.github.zimbrel.qorvel.core.refresh.guideAddressOf
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.ask_channel_name
import io.github.zimbrel.qorvel.resources.ask_first_number
import io.github.zimbrel.qorvel.resources.ask_first_number_invalid
import io.github.zimbrel.qorvel.resources.ask_first_number_label
import io.github.zimbrel.qorvel.resources.ask_group_default
import io.github.zimbrel.qorvel.resources.ask_group_name
import io.github.zimbrel.qorvel.resources.ask_logo_address
import io.github.zimbrel.qorvel.resources.ask_logo_invalid
import io.github.zimbrel.qorvel.resources.ask_logo_original
import io.github.zimbrel.qorvel.resources.ask_name_delivered
import io.github.zimbrel.qorvel.resources.ask_name_missing
import io.github.zimbrel.qorvel.resources.ask_name_original
import io.github.zimbrel.qorvel.resources.ask_name_too_long
import io.github.zimbrel.qorvel.resources.ask_playlist_default
import io.github.zimbrel.qorvel.resources.ask_playlist_name
import io.github.zimbrel.qorvel.resources.ask_playlist_taken
import io.github.zimbrel.qorvel.resources.ask_playlist_with_channel
import io.github.zimbrel.qorvel.resources.ask_playlist_with_channels
import io.github.zimbrel.qorvel.resources.ask_save
import io.github.zimbrel.qorvel.resources.menu_change_logo
import io.github.zimbrel.qorvel.resources.menu_new_group
import io.github.zimbrel.qorvel.resources.menu_new_group_with_channel
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.menu_rename_playlist
import io.github.zimbrel.qorvel.resources.selection_channels
import io.github.zimbrel.qorvel.resources.sources_guide_address_invalid
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.RemoteTextField
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Asks for the text [asked] lacks, over the list: typed with the keyboard that OK opens, then saved by its action key or the button.
 *
 * @param corrections as [ListOrganizer.corrections].
 * @param onSave the text, or null for what the provider gives.
 */
@Composable
internal fun AskDialog(
    asked: OrganizeGesture.Asking<Channel>,
    ranked: RankedList,
    lists: ChannelLists,
    corrections: suspend (Channel) -> ChannelCorrections?,
    onSave: (String?) -> Unit,
    onCancel: () -> Unit,
) {
    val question = when (asked) {
        is OrganizeGesture.NewGroup -> newGroup(asked.channel?.let { lists.channels[it]?.name }, ranked)
        is OrganizeGesture.NewGroupOf -> asked.channels.size.let { count ->
            newGroup(pluralStringResource(Res.plurals.selection_channels, count, LocalFormats.current.number(count)), ranked, Res.string.menu_new_group)
        }
        is OrganizeGesture.RenameGroup -> Question(
            Res.string.menu_rename, subject = null, Res.string.ask_group_name, proposed = ranked.nameOf(asked.group).orEmpty(), Answer.NAME,
        )
        is PlaylistGesture.Make -> asked.channel?.let { lists.channels[it]?.name }.let { channel ->
            newPlaylist(Said(if (channel == null) Res.string.menu_new_playlist else Res.string.ask_playlist_with_channel), subject = channel, lists)
        }
        is PlaylistGesture.MakeOf -> asked.channels.size.let { count ->
            newPlaylist(Said { pluralStringResource(Res.plurals.ask_playlist_with_channels, count, LocalFormats.current.number(count)) }, subject = null, lists)
        }
        is PlaylistGesture.Rename -> lists.playlistOf(asked.playlist).let { its ->
            Question(
                Res.string.menu_rename_playlist, subject = null, Res.string.ask_playlist_name, proposed = its?.name.orEmpty(), Answer.PLAYLIST,
                refusal = { refusalOf(it, lists.playlists - setOfNotNull(its)) },
            )
        }
        is PlaylistGesture.Renumber -> lists.playlistOf(asked.playlist).let { its ->
            Question(
                Res.string.ask_first_number, subject = its?.name, Res.string.ask_first_number_label, proposed = (its?.firstNumber ?: 1).toString(), Answer.NUMBER,
                isToReplace = true,
            )
        }
        is OrganizeGesture.RenameChannel -> given(asked.channel, corrections)?.let { (its) -> rename(asked.channel, lists, its) }
        is OrganizeGesture.ChangeLogo -> given(asked.channel, corrections)?.let { (its) -> changeLogo(asked.channel, lists, its) }
    }
    if (question != null) QuestionDialog(question, onSave, onCancel)
}

/** What is asked, about [subject]: the [proposed] text is there already, for what is typed to replace it or to follow it. */
internal class Question(
    val title: Said,
    val subject: String?,
    val label: StringResource,
    val proposed: String,
    val answer: Answer,
    val isToReplace: Boolean = false,
    /** Names the way back to what the provider gives, null when it is there. */
    val original: StringResource? = null,
    /** What to say of an answer that is one, but that cannot be given here; null when it can. */
    val refusal: (String) -> Said? = { null },
) {
    constructor(
        title: StringResource, subject: String?, label: StringResource, proposed: String, answer: Answer, isToReplace: Boolean = false, original: StringResource? = null,
        refusal: (String) -> Said? = { null },
    ) : this(Said(title), subject, label, proposed, answer, isToReplace, original, refusal)
}

/** The answers: what is typed, as it is kept or null when it cannot be, and what to say then. */
internal enum class Answer(val refusal: StringResource, val maxLength: Int, val keyboard: KeyboardOptions, val read: (String) -> String?) {
    /** Far above what a line of the list shows. */
    NAME(Res.string.ask_name_missing, 100, KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), { it.trim().ifEmpty { null } }),

    /** It takes more than what is kept, for a longer one to be refused with a word rather than cut. */
    PLAYLIST(Res.string.ask_name_missing, 100, NAME.keyboard, { PlaylistName.of(it).ifEmpty { null } }),

    /** One that the digits of a remote can give. */
    NUMBER(
        Res.string.ask_first_number_invalid, NumberEntry.MAX_DIGITS,
        KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        { typed -> typed.trim().toIntOrNull()?.takeIf { it in 1..PlaylistContent.LAST_FIRST_NUMBER }?.toString() },
    ),
    LOGO(
        // Above what is kept: a longer one is refused with a word, not ignored.
        Res.string.ask_logo_invalid, 4 * ChannelLimits.MAX_ADDRESS_LENGTH,
        KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), { Logo.typed(it)?.address },
    ),
    GUIDE(
        Res.string.sources_guide_address_invalid, 4 * ChannelLimits.MAX_ADDRESS_LENGTH,
        KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), ::guideAddressOf,
    ),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuestionDialog(question: Question, onSave: (String?) -> Unit, onCancel: () -> Unit) {
    val answer = question.answer
    // What was there at first: the list may give another name meanwhile, which would pass this one for typed.
    val proposed = remember { question.proposed }
    val state = remember { proposed.let { TextFieldState(it, if (question.isToReplace) TextRange(0, it.length) else TextRange(it.length)) } }
    // What was refused, told until it changes.
    var refused by remember { mutableStateOf<Pair<String, Said>?>(null) }
    val field = remember { FocusRequester() }
    val button = remember { FocusRequester() }
    val save: () -> Unit = {
        val typed = state.text.toString()
        val text = answer.read(typed)
        val isAsBefore = !question.isToReplace && typed == proposed
        val refusal = if (text == null) Said(answer.refusal) else if (isAsBefore) null else question.refusal(text)
        when {
            refusal != null -> {
                refused = typed to refusal
                field.requestFocus()
            }
            isAsBefore -> onCancel()
            else -> onSave(text)
        }
    }
    // At the top, for the on-screen keyboard not to cover it.
    CadranDialog(onCancel, Modifier.fillMaxSize().wrapContentSize(Alignment.TopCenter).padding(top = 48.dp, bottom = 12.dp).asking(question.title.said(), question.subject), margin = 0.dp) {
        Text(question.title.said(), style = MaterialTheme.typography.titleLarge)
        question.subject?.let { Text(it, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        RemoteTextField(
            state, stringResource(question.label),
            onUp = { true },
            onDown = { button.requestFocus() },
            onAction = save,
            keyboard = answer.keyboard,
            modifier = Modifier.focusRequester(field),
            // As for the address of a source: it may hold credentials, that of a guide most often.
            hidesOnceLeft = answer == Answer.GUIDE || answer == Answer.LOGO && state.text.any { it == '?' || it == '@' },
            // One that is longer already can be edited, not made longer.
            inputTransformation = InputTransformation.maxLength(maxOf(answer.maxLength, proposed.length)),
        )
        refused?.takeIf { (typed) -> state.text.contentEquals(typed) }?.let { (_, why) ->
            Text(why.said(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(save, Modifier.focusRequester(button), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_save)) }
            question.original?.let { Button({ onSave(null) }, colors = cadranButtonColors()) { Text(stringResource(it)) } }
            Button(onCancel, colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
        }
        LaunchedEffect(Unit) { field.requestFocus() }
    }
}

/** What the household gave [channel], none when it cannot be read; null until it is known. */
@Composable
private fun given(channel: Channel, corrections: suspend (Channel) -> ChannelCorrections?): Read? =
    produceState<Read?>(null, channel) { value = Read(corrections(channel)) }.value

private data class Read(val corrections: ChannelCorrections?)

@Composable
private fun rename(channel: Channel, lists: ChannelLists, given: ChannelCorrections?): Question {
    val isRenamed = given?.name != null
    return Question(
        Res.string.menu_rename,
        // The list may show another name than the one delivered: the user's, or one without its country prefix nor its quality marks.
        subject = (if (isRenamed) given.deliveredName else lists.channels[channel]?.deliveredName)?.let { stringResource(Res.string.ask_name_delivered, it) },
        Res.string.ask_channel_name,
        proposed = given?.name ?: lists.channels[channel]?.name.orEmpty(),
        Answer.NAME,
        original = if (isRenamed) Res.string.ask_name_original else null,
    )
}

/** The address of the provider is not shown: it may hold credentials the user never typed. */
private fun changeLogo(channel: Channel, lists: ChannelLists, given: ChannelCorrections?) = Question(
    Res.string.menu_change_logo, subject = lists.channels[channel]?.name, Res.string.ask_logo_address, proposed = given?.logoUrl.orEmpty(), Answer.LOGO,
    original = if (given?.logoUrl != null) Res.string.ask_logo_original else null,
)

@Composable
private fun newPlaylist(title: Said, subject: String?, lists: ChannelLists) = Question(
    title, subject, Res.string.ask_playlist_name,
    proposed = freeName(Res.string.ask_playlist_default) { name -> lists.playlists.none { it.name.equals(name, ignoreCase = true) } },
    Answer.PLAYLIST, isToReplace = true, refusal = { refusalOf(it, lists.playlists) },
)

/** Why no playlist can be called [name] beside [others]. */
private fun refusalOf(name: String, others: List<EffectivePlaylist>): Said? = playlistRefusal(name, others.map { it.name })

/** The same, [others] being their names. */
internal fun playlistRefusal(name: String, others: List<String>): Said? = when (PlaylistName.refusal(name, others)) {
    null -> null
    PlaylistName.Refusal.EMPTY -> Said(Res.string.ask_name_missing)
    PlaylistName.Refusal.TOO_LONG -> Said { stringResource(Res.string.ask_name_too_long, PlaylistName.MAX_LENGTH) }
    PlaylistName.Refusal.TAKEN -> Said(Res.string.ask_playlist_taken)
}

/** [name], which takes a number, with the first one that [isFree]. */
@Composable
internal fun freeName(name: StringResource, isFree: (String) -> Boolean): String {
    var number = 1
    var named = stringResource(name, number)
    while (!isFree(named)) named = stringResource(name, ++number)
    return named
}

@Composable
private fun newGroup(channel: String?, ranked: RankedList, title: StringResource? = null): Question {
    val taken = ranked.groups.mapNotNull { ranked.nameOf(it.key) }.toSet()
    val name = freeName(Res.string.ask_group_default) { it !in taken }
    return Question(title ?: if (channel == null) Res.string.menu_new_group else Res.string.menu_new_group_with_channel, subject = channel, Res.string.ask_group_name, proposed = name, Answer.NAME, isToReplace = true)
}
