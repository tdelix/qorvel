package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.ask_channel_name
import io.github.zimbrel.qorvel.resources.ask_group_default
import io.github.zimbrel.qorvel.resources.ask_group_name
import io.github.zimbrel.qorvel.resources.ask_name_delivered
import io.github.zimbrel.qorvel.resources.ask_name_missing
import io.github.zimbrel.qorvel.resources.ask_name_original
import io.github.zimbrel.qorvel.resources.ask_save
import io.github.zimbrel.qorvel.resources.groups_unnamed
import io.github.zimbrel.qorvel.resources.menu_new_group
import io.github.zimbrel.qorvel.resources.menu_new_group_with_channel
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.organize_channel_hidden
import io.github.zimbrel.qorvel.resources.organize_country_hidden
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.organize_favourite_added
import io.github.zimbrel.qorvel.resources.organize_favourite_removed
import io.github.zimbrel.qorvel.resources.organize_gone_deleted
import io.github.zimbrel.qorvel.resources.organize_group_deleted
import io.github.zimbrel.qorvel.resources.organize_group_hidden
import io.github.zimbrel.qorvel.resources.organize_group_joined
import io.github.zimbrel.qorvel.resources.organize_group_left
import io.github.zimbrel.qorvel.resources.organize_group_made
import io.github.zimbrel.qorvel.resources.organize_shown_again
import io.github.zimbrel.qorvel.resources.organize_theme_hidden
import io.github.zimbrel.qorvel.resources.organize_undo_action
import io.github.zimbrel.qorvel.resources.organize_undone
import io.github.zimbrel.qorvel.resources.organize_wrong_time
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.providerName
import org.jetbrains.compose.resources.stringResource

/** What came of the last change of the list, under it, with the way back as long as there is one. */
@Composable
internal fun EditTold(edits: ListEdits) {
    val told by edits.told.collectAsState()
    val shown = told ?: return
    val words = shown.words() ?: return
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(CadranColors.Banner).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            words, style = text(14, CadranColors.Text), maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (shown.offersUndo) Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = edits::undo).padding(horizontal = 12.dp), Alignment.Center) {
            BasicText(stringResource(Res.string.organize_undo_action), style = text(14, LocalUiAppColors.current.accent, FontWeight.Bold))
        }
    }
}

/** What to say of a change, null for one that shows by itself. */
@Composable
private fun ListEdits.Told.words(): String? {
    val channel = providerName(named.channel.orEmpty())
    val group = providerName(named.group.orEmpty().ifEmpty { stringResource(Res.string.groups_unnamed) })
    return when (end) {
        GestureEnd.WrongTime -> stringResource(Res.string.organize_wrong_time)
        GestureEnd.Failed -> stringResource(Res.string.organize_failed)
        // The PIN is asked for instead.
        GestureEnd.Locked -> null
        GestureEnd.Done, is GestureEnd.GroupMade -> when (val done = gesture) {
            is OrganizeGesture.AddFavourite -> stringResource(Res.string.organize_favourite_added, channel)
            is OrganizeGesture.RemoveFavourite -> stringResource(Res.string.organize_favourite_removed, channel)
            is OrganizeGesture.AddToGroup -> stringResource(Res.string.organize_group_joined, group, channel)
            is OrganizeGesture.RemoveFromGroup -> stringResource(Res.string.organize_group_left, group, channel)
            is OrganizeGesture.DeleteGroup -> stringResource(Res.string.organize_group_deleted, group)
            is OrganizeGesture.HideChannel -> stringResource(Res.string.organize_channel_hidden, channel)
            is OrganizeGesture.HideCountry -> stringResource(Res.string.organize_country_hidden, countryTitle(done.country))
            is OrganizeGesture.HideTheme -> stringResource(Res.string.organize_theme_hidden, groupTitle(Theme(done.theme), name = null))
            is OrganizeGesture.HideGroup -> stringResource(
                Res.string.organize_group_hidden, OrderContainer.decode(done.group)?.takeIf { it !is ProviderGroup }?.let { fullTitle(it, name = null) } ?: group,
            )
            is OrganizeGesture.HideAll -> stringResource(Res.string.organize_group_hidden, group)
            is OrganizeGesture.Show -> stringResource(
                if (named.isGone) Res.string.organize_gone_deleted else Res.string.organize_shown_again,
                when (val item = done.item) {
                    is ProviderGroup -> providerName(named.channel.orEmpty().ifEmpty { stringResource(Res.string.groups_unnamed) })
                    is OrderContainer -> fullTitle(item, name = null)
                    else -> channel
                },
            )
            is OrganizeGesture.Undo -> stringResource(Res.string.organize_undone)
            // The list shows the new name.
            is Given -> if (done.gesture is OrganizeGesture.NewGroup) stringResource(Res.string.organize_group_made, providerName(done.text.orEmpty())) else null
            else -> null
        }
    }
}

/** Asks over the list for the name that a change of [editing] waits for, [groups] being those shown. */
@Composable
internal fun NameAsked(editing: ListEditing, groups: List<LiveGroup>) {
    val asked by editing.edits.toName.collectAsState()
    val gesture = asked ?: return
    key(gesture) {
        val question = when (gesture) {
            is OrganizeGesture.NewGroup -> newGroup(gesture.channel, groups)
            is OrganizeGesture.RenameGroup -> NameQuestion(
                stringResource(Res.string.menu_rename), null, stringResource(Res.string.ask_group_name), groups.firstOrNull { it.key == gesture.group }?.name.orEmpty(),
            )
            is OrganizeGesture.RenameChannel -> {
                var isRead by remember { mutableStateOf(false) }
                val given by produceState<ChannelCorrections?>(null) { value = editing.correctionsOf(gesture.channel); isRead = true }
                if (isRead) rename(nameOf(gesture.channel, groups), given) else null
            }
            else -> null
        }
        question?.let { NameSheet(it, editing.edits::name, editing.edits::cancel) }
    }
}

private fun nameOf(channel: Channel, groups: List<LiveGroup>): String =
    groups.firstNotNullOfOrNull { group -> group.channels.firstOrNull { it.channel == channel } }?.name.orEmpty()

/** A name is asked for, about [subject]: [proposed] is there already, for what is typed to replace it or to follow it. */
internal class NameQuestion(
    val title: String,
    val subject: String?,
    val label: String,
    val proposed: String,
    val isToReplace: Boolean = false,
    /** Whether the name of the provider can come back. */
    val hasOriginal: Boolean = false,
)

@Composable
private fun newGroup(channel: Channel?, groups: List<LiveGroup>): NameQuestion {
    val taken = groups.mapNotNullTo(HashSet()) { it.name }
    var number = 1
    var name = stringResource(Res.string.ask_group_default, number)
    while (name in taken) name = stringResource(Res.string.ask_group_default, ++number)
    return NameQuestion(
        stringResource(if (channel == null) Res.string.menu_new_group else Res.string.menu_new_group_with_channel),
        channel?.let { providerName(nameOf(it, groups)) }, stringResource(Res.string.ask_group_name), name, isToReplace = true,
    )
}

/** The list may show another name than the one delivered: the viewer's, or one made simpler. */
@Composable
private fun rename(shown: String, given: ChannelCorrections?): NameQuestion = NameQuestion(
    stringResource(Res.string.menu_rename), given?.deliveredName?.let { stringResource(Res.string.ask_name_delivered, providerName(it)) },
    stringResource(Res.string.ask_channel_name), given?.name ?: shown, hasOriginal = given?.name != null,
)

/** [question] over the whole window, at its top: the keyboard is at the bottom. [onSave] is given the name, or null for the provider's. */
@Composable
internal fun NameSheet(question: NameQuestion, onSave: (String?) -> Unit, onCancel: () -> Unit) {
    Dialog(onCancel, DialogProperties(usePlatformDefaultWidth = false)) {
        val still = remember { MutableInteractionSource() }
        Box(Modifier.fillMaxSize().clickable(still, indication = null, onClick = onCancel).statusBarsPadding().imePadding(), Alignment.TopCenter) {
            NamePanel(question, onSave, onCancel, Modifier.clickable(still, indication = null) {})
        }
    }
}

@Composable
internal fun NamePanel(question: NameQuestion, onSave: (String?) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    // What was there at first: the list may give another name meanwhile, which would pass this one for typed.
    val proposed = remember { question.proposed }
    val state = remember { TextFieldState(proposed, if (question.isToReplace) TextRange(0, proposed.length) else TextRange(proposed.length)) }
    var isMissing by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val save = {
        val typed = state.text.toString()
        val name = typed.trim()
        when {
            name.isEmpty() -> isMissing = true
            !question.isToReplace && typed == proposed -> onCancel()
            else -> onSave(name)
        }
    }
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, RoundedCornerShape(16.dp)).verticalScroll(rememberScrollState()).padding(20.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        BasicText(question.title, style = text(19, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })
        question.subject?.let { BasicText(it, style = text(15, CadranColors.TextSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        BasicText(question.label, style = text(13, CadranColors.TextSecondary))
        BasicTextField(
            state,
            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRequester(field).background(LocalUiAppColors.current.background, shape).border(1.dp, LocalUiAppColors.current.accent, shape)
                .padding(12.dp).semantics { contentDescription = question.label },
            // One that is longer already can be edited, not made longer.
            inputTransformation = InputTransformation.maxLength(maxOf(MAX_NAME, proposed.length)),
            textStyle = text(16, CadranColors.Text),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            onKeyboardAction = { save() },
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(LocalUiAppColors.current.accent),
        )
        if (isMissing && state.text.isBlank()) BasicText(
            stringResource(Res.string.ask_name_missing), style = text(14, ERROR), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GuideButton(stringResource(Res.string.ask_save), isMain = true, save)
            if (question.hasOriginal) GuideButton(stringResource(Res.string.ask_name_original), isMain = false) { onSave(proposed) }
            GuideButton(stringResource(Res.string.ask_cancel), isMain = false, onCancel)
        }
        LaunchedEffect(Unit) { field.requestFocus() }
    }
}

/** Far above what a line of the list shows. */
private const val MAX_NAME = 100
private val ERROR = Color(0xFFF0686C)
