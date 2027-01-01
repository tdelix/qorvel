package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.ChannelLimits
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PlaylistName
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.ask_channel_name
import io.github.zimbrel.qorvel.resources.ask_group_default
import io.github.zimbrel.qorvel.resources.ask_group_name
import io.github.zimbrel.qorvel.resources.ask_logo_address
import io.github.zimbrel.qorvel.resources.ask_logo_invalid
import io.github.zimbrel.qorvel.resources.ask_logo_original
import io.github.zimbrel.qorvel.resources.ask_name_delivered
import io.github.zimbrel.qorvel.resources.ask_name_missing
import io.github.zimbrel.qorvel.resources.ask_name_original
import io.github.zimbrel.qorvel.resources.ask_name_too_long
import io.github.zimbrel.qorvel.resources.ask_playlist_taken
import io.github.zimbrel.qorvel.resources.ask_save
import io.github.zimbrel.qorvel.resources.groups_placed
import io.github.zimbrel.qorvel.resources.groups_unnamed
import io.github.zimbrel.qorvel.resources.guide_gaps_undone
import io.github.zimbrel.qorvel.resources.menu_change_logo
import io.github.zimbrel.qorvel.resources.menu_new_group
import io.github.zimbrel.qorvel.resources.menu_new_group_with_channel
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.organize_channel_hidden
import io.github.zimbrel.qorvel.resources.organize_country_hidden
import io.github.zimbrel.qorvel.resources.organize_engine_chosen
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.organize_favourite_added
import io.github.zimbrel.qorvel.resources.organize_favourite_removed
import io.github.zimbrel.qorvel.resources.organize_gone_deleted
import io.github.zimbrel.qorvel.resources.organize_group_deleted
import io.github.zimbrel.qorvel.resources.organize_group_hidden
import io.github.zimbrel.qorvel.resources.organize_group_joined
import io.github.zimbrel.qorvel.resources.organize_group_kept
import io.github.zimbrel.qorvel.resources.organize_group_left
import io.github.zimbrel.qorvel.resources.organize_group_made
import io.github.zimbrel.qorvel.resources.organize_group_renamed_elsewhere
import io.github.zimbrel.qorvel.resources.organize_logo_changed
import io.github.zimbrel.qorvel.resources.organize_moved
import io.github.zimbrel.qorvel.resources.organize_not_kept
import io.github.zimbrel.qorvel.resources.organize_recent_removed
import io.github.zimbrel.qorvel.resources.organize_shown_again
import io.github.zimbrel.qorvel.resources.organize_theme_hidden
import io.github.zimbrel.qorvel.resources.organize_undo_action
import io.github.zimbrel.qorvel.resources.organize_undone
import io.github.zimbrel.qorvel.resources.organize_wrong_time
import io.github.zimbrel.qorvel.resources.renames_refused
import io.github.zimbrel.qorvel.resources.renames_taken
import io.github.zimbrel.qorvel.resources.same_refused
import io.github.zimbrel.qorvel.resources.same_separated
import io.github.zimbrel.qorvel.resources.same_taken
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.SameGesture
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import io.github.zimbrel.qorvel.ui.providerName
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What came of the last change of the list, under it, with the way back as long as there is one. */
@Composable
internal fun EditTold(edits: ListEdits) {
    val told by edits.told.collectAsState()
    val shown = told ?: return
    val words = shown.words() ?: return
    ToldLine(words, if (shown.offersUndo) edits::undo else null)
}

/** [words] of a change, under what it is of, and what takes it back, null when nothing does. */
@Composable
internal fun ToldLine(words: String, onUndo: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(CadranColors.Banner).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            words, style = text(14, CadranColors.Text), maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (onUndo != null) Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onUndo).padding(horizontal = 12.dp), Alignment.Center) {
            BasicText(stringResource(Res.string.organize_undo_action), style = text(14, LocalUiAppColors.current.accent, FontWeight.Bold))
        }
    }
}

/** What to say of a change, null for one that shows by itself. */
@Composable
private fun ListEdits.Told.words(): String? {
    val channel = providerName(named.channel.orEmpty())
    // A change of several channels names none of them.
    val its = gesture.severalChannels()?.let { if (it == 1 && named.channel != null) channel else channelsCounted(it) }.orEmpty()
    val group = providerName(named.group.orEmpty().ifEmpty { stringResource(Res.string.groups_unnamed) })
    return when (end) {
        GestureEnd.WrongTime -> stringResource(Res.string.organize_wrong_time)
        GestureEnd.NotKept -> stringResource(Res.string.organize_not_kept)
        GestureEnd.Failed -> stringResource(Res.string.organize_failed)
        // The PIN is asked for instead.
        GestureEnd.Locked -> null
        GestureEnd.GroupKept -> stringResource(Res.string.organize_group_kept)
        GestureEnd.GroupRenamed -> stringResource(Res.string.organize_group_renamed_elsewhere)
        GestureEnd.Done, is GestureEnd.GroupMade -> when (val done = gesture) {
            is OrganizeGesture.AddFavourite -> stringResource(Res.string.organize_favourite_added, channel)
            is OrganizeGesture.RemoveFavourite -> stringResource(Res.string.organize_favourite_removed, channel)
            is OrganizeGesture.AddToGroup -> stringResource(Res.string.organize_group_joined, group, channel)
            is OrganizeGesture.RemoveFromGroup -> stringResource(Res.string.organize_group_left, group, channel)
            is OrganizeGesture.DeleteGroup -> stringResource(Res.string.organize_group_deleted, group)
            is OrganizeGesture.HideChannel -> stringResource(Res.string.organize_channel_hidden, channel)
            is OrganizeGesture.HideCountry -> stringResource(Res.string.organize_country_hidden, countryTitle(done.country))
            is OrganizeGesture.HideTheme -> stringResource(Res.string.organize_theme_hidden, groupTitle(Theme(done.theme), name = null))
            is OrganizeGesture.HideGroup -> stringResource(Res.string.organize_group_hidden, titleOf(done.group, group))
            is OrganizeGesture.HideAll ->
                if (done.channels.size == 1 && done.groups.isEmpty() && named.channel != null) stringResource(Res.string.organize_channel_hidden, channel)
                else hiddenText(done.channels.size, done.groups, done.groups.singleOrNull()?.let { titleOf(it, group) }.orEmpty())
            is OrganizeGesture.AddFavourites -> stringResource(Res.string.organize_favourite_added, its)
            is OrganizeGesture.RemoveFavourites -> stringResource(Res.string.organize_favourite_removed, its)
            is OrganizeGesture.RemoveFromRecent -> if (done.channels.size == 1 && named.channel != null) stringResource(Res.string.organize_recent_removed, channel) else recentRemovedText(done.channels.size)
            is OrganizeGesture.AddAllToGroup -> stringResource(Res.string.organize_group_joined, group, its)
            is OrganizeGesture.RemoveAllFromGroup -> stringResource(Res.string.organize_group_left, group, its)
            is OrganizeGesture.MoveChannels, is OrganizeGesture.MoveGroups -> stringResource(Res.string.organize_moved)
            is OrganizeGesture.Show -> stringResource(
                if (named.isGone) Res.string.organize_gone_deleted else Res.string.organize_shown_again,
                when (val item = done.item) {
                    is ProviderGroup -> providerName(named.channel.orEmpty().ifEmpty { stringResource(Res.string.groups_unnamed) })
                    is OrderContainer -> fullTitle(item, name = null)
                    else -> channel
                },
            )
            is OrganizeGesture.ShowAll -> itemsShownText(done.items.size)
            is OrganizeGesture.ChooseEngine -> stringResource(Res.string.organize_engine_chosen, channel, engineName(done.engine))
            is OrganizeGesture.PlaceChannel -> done.place.told(channel)
            is OrganizeGesture.PlaceGroup -> done.place.told(group)
            is OrganizeGesture.TakeRenamed -> stringResource(Res.string.renames_taken, channel, providerName(named.former.orEmpty()))
            is OrganizeGesture.RefuseRenamed -> stringResource(Res.string.renames_refused, channel, providerName(named.former.orEmpty()))
            is SameGesture.Take -> stringResource(Res.string.same_taken, providerName(done.name))
            is SameGesture.Refuse -> stringResource(Res.string.same_refused, providerName(done.name))
            is SameGesture.Separate -> stringResource(Res.string.same_separated, providerName(done.name))
            is OrganizeGesture.Undo -> stringResource(Res.string.organize_undone)
            is Given -> when (done.gesture) {
                is OrganizeGesture.NewGroup, is OrganizeGesture.NewGroupOf -> stringResource(Res.string.organize_group_made, providerName(done.text.orEmpty()))
                is OrganizeGesture.ChangeLogo -> stringResource(Res.string.organize_logo_changed, channel)
                // The list shows the new name.
                else -> null
            }
            else -> null
        }
    }
}

/** What the group with the key [group] is called: [name] where a provider delivers it. */
@Composable
private fun titleOf(group: String, name: String): String = OrderContainer.decode(group)?.takeIf { it !is ProviderGroup }?.let { fullTitle(it, name = null) } ?: name

/** That a country or a theme was chosen for [name], or is left to QorveL again. */
@Composable
private fun GroupCorrection.told(name: String): String {
    val isChosen = when (this) {
        is GroupCorrection.Name -> this.name != null
        is GroupCorrection.InCountry -> code != null
        is GroupCorrection.WithTheme -> code != null
    }
    return stringResource(if (isChosen) Res.string.groups_placed else Res.string.guide_gaps_undone, name)
}

private fun OrganizeGesture<Channel>.severalChannels(): Int? = when (this) {
    is OrganizeGesture.AddFavourites -> channels.size
    is OrganizeGesture.RemoveFavourites -> channels.size
    is OrganizeGesture.AddAllToGroup -> channels.size
    is OrganizeGesture.RemoveAllFromGroup -> channels.size
    else -> null
}

/** Asks for the PIN that a change of [editing] waits for; once it [isKept], the changes that follow do without. */
@Composable
internal fun PinAsked(editing: ListEditing, isKept: Boolean = false) {
    val asked by editing.edits.toUnlock.collectAsState()
    val gesture = asked ?: return
    val pin = editing.pin ?: return
    key(gesture) { PinSheet(pin, onRight = { if (editing.edits.toUnlock.value === gesture) editing.edits.unlock(it, isKept) }, onCancel = editing.edits::cancel) }
}

/** Asks over the list for the text that a change of [editing] waits for, [groups] being those shown. */
@Composable
internal fun NameAsked(editing: ListEditing, groups: List<LiveGroup>) {
    val asked by editing.edits.toName.collectAsState()
    val gesture = asked ?: return
    key(gesture) {
        val question = when (gesture) {
            is OrganizeGesture.NewGroup -> newGroup(gesture.channel?.let { providerName(nameOf(it, groups)) }, groups)
            is OrganizeGesture.NewGroupOf -> newGroup(gesture.channels.singleOrNull()?.let { providerName(nameOf(it, groups)) } ?: channelsCounted(gesture.channels.size), groups)
            is OrganizeGesture.RenameGroup -> NameQuestion(
                stringResource(Res.string.menu_rename), null, stringResource(Res.string.ask_group_name), groups.firstOrNull { it.key == gesture.group }?.name.orEmpty(),
            )
            is OrganizeGesture.RenameChannel -> given(editing, gesture.channel)?.let { rename(nameOf(gesture.channel, groups), it.corrections) }
            is OrganizeGesture.ChangeLogo -> given(editing, gesture.channel)?.let { changeLogo(nameOf(gesture.channel, groups), it.corrections) }
            else -> null
        }
        question?.let { NameSheet(it, editing.edits::name, editing.edits::cancel) }
    }
}

/** What the household gave [channel], none when it cannot be read; null until it is known. */
@Composable
private fun given(editing: ListEditing, channel: Channel): Read? = produceState<Read?>(null) { value = Read(editing.correctionsOf(channel)) }.value

private class Read(val corrections: ChannelCorrections?)

private fun nameOf(channel: Channel, groups: List<LiveGroup>): String =
    groups.firstNotNullOfOrNull { group -> group.channels.firstOrNull { it.channel == channel } }?.name.orEmpty()

/** What can be typed: as it is kept, or null when it cannot be, and what is said then. */
internal enum class Typed(val refusal: StringResource, val maxLength: Int, val keyboard: KeyboardOptions, val read: (String) -> String?) {
    /** Far above what a line of the list shows. */
    NAME(Res.string.ask_name_missing, 100, KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), { it.trim().ifEmpty { null } }),
    LOGO(
        // Above what is kept: a longer one is refused with a word, not ignored.
        Res.string.ask_logo_invalid, 4 * ChannelLimits.MAX_ADDRESS_LENGTH,
        KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), { Logo.typed(it)?.address },
    ),
    PLAYLIST(Res.string.ask_name_missing, 4 * PlaylistName.MAX_LENGTH, NAME.keyboard, { PlaylistName.of(it).ifEmpty { null } });

    /** Whether [text] shows as dots once its field is left: an address may hold credentials. */
    fun hides(text: CharSequence): Boolean = this == LOGO && text.any { it == '?' || it == '@' }
}

/** A name, or the address of a logo, is asked for, about [subject]: [proposed] is there already, for what is typed to replace it or to follow it. */
internal class NameQuestion(
    val title: String,
    val subject: String?,
    val label: String,
    val proposed: String,
    val isToReplace: Boolean = false,
    /** Names the way back to what the provider gives, null when it is there. */
    val original: StringResource? = null,
    val typed: Typed = Typed.NAME,
    /** Why what was typed, as it is kept, cannot be the name: null when it can. */
    val refusal: (String) -> PlaylistName.Refusal? = { null },
)

@Composable
private fun newGroup(subject: String?, groups: List<LiveGroup>): NameQuestion {
    val taken = groups.mapNotNullTo(HashSet()) { it.name }
    var number = 1
    var name = stringResource(Res.string.ask_group_default, number)
    while (name in taken) name = stringResource(Res.string.ask_group_default, ++number)
    return NameQuestion(
        stringResource(if (subject == null) Res.string.menu_new_group else Res.string.menu_new_group_with_channel),
        subject, stringResource(Res.string.ask_group_name), name, isToReplace = true,
    )
}

/** The list may show another name than the one delivered: the viewer's, or one made simpler. */
@Composable
private fun rename(shown: String, given: ChannelCorrections?): NameQuestion = NameQuestion(
    stringResource(Res.string.menu_rename), given?.deliveredName?.let { stringResource(Res.string.ask_name_delivered, providerName(it)) },
    stringResource(Res.string.ask_channel_name), given?.name ?: shown, original = Res.string.ask_name_original.takeIf { given?.name != null },
)

/** The address of the provider is not shown: it may hold credentials the viewer never typed. */
@Composable
private fun changeLogo(name: String, given: ChannelCorrections?): NameQuestion = NameQuestion(
    stringResource(Res.string.menu_change_logo), providerName(name), stringResource(Res.string.ask_logo_address), given?.logoUrl.orEmpty(),
    original = Res.string.ask_logo_original.takeIf { given?.logoUrl != null }, typed = Typed.LOGO,
)

/** Asks [question] over the whole window. [onSave] is given what was typed, or null for what the provider gives. */
@Composable
internal fun NameSheet(question: NameQuestion, onSave: (String?) -> Unit, onCancel: () -> Unit) = Sheet(onCancel) { NamePanel(question, onSave, onCancel, it) }

@Composable
internal fun NamePanel(question: NameQuestion, onSave: (String?) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    // What was there at first: the list may give another name meanwhile, which would pass this one for typed.
    val proposed = remember { question.proposed }
    val state = remember { TextFieldState(proposed, if (question.isToReplace) TextRange(0, proposed.length) else TextRange(proposed.length)) }
    // What was refused, told until it changes.
    var refused by remember { mutableStateOf<Pair<String, PlaylistName.Refusal?>?>(null) }
    var isFocused by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val save = {
        val typed = state.text.toString()
        val kept = question.typed.read(typed)
        when {
            kept == null -> refused = typed to null
            !question.isToReplace && typed == proposed -> onCancel()
            question.refusal(kept) != null -> refused = typed to question.refusal(kept)
            else -> onSave(kept)
        }
    }
    val shape = RoundedCornerShape(10.dp)
    SheetPanel(question.title, modifier) {
        question.subject?.let { BasicText(it, style = text(15, CadranColors.TextSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        BasicText(question.label, style = text(13, CadranColors.TextSecondary))
        BasicTextField(
            state,
            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRequester(field).background(LocalUiAppColors.current.background, shape).border(1.dp, LocalUiAppColors.current.accent, shape)
                .onFocusChanged { isFocused = it.isFocused }.padding(12.dp).semantics { contentDescription = question.label },
            // One that is longer already can be edited, not made longer.
            inputTransformation = InputTransformation.maxLength(maxOf(question.typed.maxLength, proposed.length)),
            textStyle = text(16, CadranColors.Text),
            outputTransformation = if (!isFocused && question.typed.hides(state.text)) OutputTransformation { replace(0, length, "•".repeat(length)) } else null,
            keyboardOptions = question.typed.keyboard,
            onKeyboardAction = { save() },
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(LocalUiAppColors.current.accent),
        )
        val no = refused
        if (no != null && state.text.contentEquals(no.first)) BasicText(
            when (no.second) {
                PlaylistName.Refusal.TOO_LONG -> stringResource(Res.string.ask_name_too_long, PlaylistName.MAX_LENGTH)
                PlaylistName.Refusal.TAKEN -> stringResource(Res.string.ask_playlist_taken)
                PlaylistName.Refusal.EMPTY, null -> stringResource(question.typed.refusal)
            },
            style = text(14, ERROR), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GuideButton(stringResource(Res.string.ask_save), isMain = true, save)
            question.original?.let { GuideButton(stringResource(it), isMain = false) { onSave(null) } }
            GuideButton(stringResource(Res.string.ask_cancel), isMain = false, onCancel)
        }
        LaunchedEffect(Unit) { field.requestFocus() }
    }
}

private val ERROR = Color(0xFFF0686C)
