package io.github.zimbrel.qorvel.tv.sources

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.refresh.SetAside
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.channels_received
import io.github.zimbrel.qorvel.resources.channels_skipped
import io.github.zimbrel.qorvel.resources.source_address_label
import io.github.zimbrel.qorvel.resources.source_address_refused
import io.github.zimbrel.qorvel.resources.source_cancel
import io.github.zimbrel.qorvel.resources.source_checking
import io.github.zimbrel.qorvel.resources.source_has_vault
import io.github.zimbrel.qorvel.resources.source_load
import io.github.zimbrel.qorvel.resources.source_loading
import io.github.zimbrel.qorvel.resources.source_list_name_label
import io.github.zimbrel.qorvel.resources.source_mac_label
import io.github.zimbrel.qorvel.resources.source_memory_only
import io.github.zimbrel.qorvel.resources.source_move_message
import io.github.zimbrel.qorvel.resources.source_move_title
import io.github.zimbrel.qorvel.resources.source_name_label
import io.github.zimbrel.qorvel.resources.source_password_label
import io.github.zimbrel.qorvel.resources.source_portal_label
import io.github.zimbrel.qorvel.resources.source_saved
import io.github.zimbrel.qorvel.resources.source_secrets_message
import io.github.zimbrel.qorvel.resources.source_secrets_title
import io.github.zimbrel.qorvel.resources.source_serial_label
import io.github.zimbrel.qorvel.resources.source_server_label
import io.github.zimbrel.qorvel.resources.source_storage_away
import io.github.zimbrel.qorvel.resources.source_title
import io.github.zimbrel.qorvel.resources.source_type_m3u
import io.github.zimbrel.qorvel.resources.source_type_m3u_about
import io.github.zimbrel.qorvel.resources.source_type_stalker
import io.github.zimbrel.qorvel.resources.source_type_stalker_about
import io.github.zimbrel.qorvel.resources.source_type_xtream
import io.github.zimbrel.qorvel.resources.source_type_xtream_about
import io.github.zimbrel.qorvel.resources.source_username_label
import io.github.zimbrel.qorvel.resources.source_waiting
import io.github.zimbrel.qorvel.resources.source_waits_turn
import io.github.zimbrel.qorvel.resources.sources_manage
import io.github.zimbrel.qorvel.resources.sources_shrunk
import io.github.zimbrel.qorvel.tv.ADDRESS_FIELD_TAG
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.RemoteTextField
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.text.emptyListMessage
import io.github.zimbrel.qorvel.tv.ui.text.listText
import io.github.zimbrel.qorvel.tv.ui.text.loadFailureMessage
import io.github.zimbrel.qorvel.tv.ui.text.translatedMessage
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemBorder
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Test tags of the fields; the list's address has the one the first launch is recognized by. */
internal val SourceField.tag: String get() = if (this == SourceField.LIST_URL) ADDRESS_FIELD_TAG else "source-field-$name"

/**
 * Adds a source, or asks the secrets of a saved one again, with the remote alone.
 *
 * @param onManage shows all that is kept of the sources and of the guides.
 * @param onVault leads to the vault of the household, beside the first source alone: with one, the settings do; null where none is offered.
 * @param onBack Back was pressed while no step runs; it cancels the one that does.
 */
@Composable
fun SourceScreen(state: SourceState.Editing, flow: SourceFlow, onManage: () -> Unit, onVault: (() -> Unit)? = null, onBack: () -> Unit) {
    BackHandler { if (state.progress != null) flow.cancel() else onBack() }
    // The first screen of a new viewer: the app's name at its top, as on the screens behind it.
    Box(Modifier.fillMaxSize()) {
        Brand(Modifier.padding(start = 32.dp, top = 22.dp))
        WithBoundedText {
            Row(
                modifier = Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = LINES_TOP, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(48.dp),
            ) {
                // A new form is a new screen: its focus and its scroll start over.
                key(state.form) { EntryForm(state, flow, onVault.takeIf { state.saved.isEmpty() && state.form.renewed == null }, Modifier.weight(1f)) }
                if (state.saved.isNotEmpty()) SavedSources(state.saved, state.form.renewed?.id, flow::open, onManage)
            }
        }
    }
}

@Composable
private fun EntryForm(state: SourceState.Editing, flow: SourceFlow, onVault: (() -> Unit)?, modifier: Modifier) {
    val form = state.form
    val first = remember { FocusRequester() }
    // Named for what is above and under the fields: measured from there, a short button or the chosen type passes before a wide field.
    val (top, bottom) = remember { FocusRequester() to FocusRequester() }
    val load = remember { FocusRequester() }
    Column(modifier.verticalScroll(rememberScrollState()).padding(4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val (title, message) = when {
            form.renewed == null -> Res.string.source_title to null
            form.isMoved -> Res.string.source_move_title to Res.string.source_move_message
            else -> Res.string.source_secrets_title to Res.string.source_secrets_message
        }
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
        form.renewed?.let { renewed -> message?.let { Text(stringResource(it, renewed.name)) } }
        if (state.memoryOnly) Text(stringResource(Res.string.source_memory_only), color = MaterialTheme.colorScheme.primary)
        if (form.renewed == null) TypeChoice(form.type, onChoose = form::choose, Modifier.focusRequester(first), field = top, isExplained = state.saved.isEmpty())
        form.fields.forEachIndexed { index, field ->
            key(field) {
                val asksFocus = form.renewed != null && index == 0
                EntryField(
                    form, field,
                    initial = index == 0,
                    last = index == form.fields.lastIndex,
                    types = first.takeIf { form.renewed == null },
                    onSubmit = flow::submit,
                    modifier = Modifier
                        .onFocusChanged { form.onFocus(field, it.hasFocus) }
                        .then(if (asksFocus) Modifier.focusRequester(first) else Modifier)
                        .then(if (index == 0) Modifier.focusRequester(top) else Modifier)
                        .then(if (index == form.fields.lastIndex) Modifier.focusRequester(bottom) else Modifier)
                        // The way to the vault, wider and under the middle of the last field, would win over it; and one Right too many in any of them would lead there.
                        .then(
                            if (onVault == null) Modifier else Modifier.focusProperties {
                                right = FocusRequester.Cancel
                                if (index == form.fields.lastIndex) down = load
                            },
                        ),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            val running = state.progress != null
            var isOnCancel by remember { mutableStateOf(false) }
            // What Cancel says of the focus as it goes is not to be heard.
            val isRunning by rememberUpdatedState(running)
            LaunchedEffect(running) {
                if (!running && isOnCancel) load.requestFocus()
                isOnCancel = false
            }
            // Never disabled: it would drop the focus, and the remote would be nowhere.
            Button(flow::submit, Modifier.focusRequester(load).focusProperties { up = bottom }, colors = cadranButtonColors()) {
                Text(stringResource(if (running) Res.string.source_loading else Res.string.source_load))
            }
            if (running) {
                Button(flow::cancel, Modifier.onFocusChanged { if (isRunning) isOnCancel = it.hasFocus }.focusProperties { up = bottom }, colors = cadranButtonColors()) {
                    Text(stringResource(Res.string.source_cancel))
                }
            } else if (onVault != null) {
                Button(onVault, Modifier.focusProperties { up = bottom }, colors = cadranButtonColors()) { Text(stringResource(Res.string.source_has_vault)) }
            }
        }
        Status(state)
        // The host of the address typed, as the name, until the user types another.
        if (form.renewed == null) LaunchedEffect(Unit) { snapshotFlow { form.entry().typedHostName }.collect(form::followAddress) }
        // After the elements, which listen to their focus by then: they would not take its colour otherwise.
        LaunchedEffect(Unit) { first.requestFocus() }
    }
}

/**
 * @param field where Down leads, from any type.
 * @param isExplained whether each type says what it asks for: who has a source already knows.
 */
@Composable
private fun TypeChoice(chosen: SourceType, onChoose: (SourceType) -> Unit, chosenModifier: Modifier, field: FocusRequester, isExplained: Boolean) {
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        SourceType.entries.forEach { type ->
            ListItem(
                selected = type == chosen,
                onClick = { onChoose(type) },
                headlineContent = { Text(stringResource(type.label), maxLines = 1) },
                supportingContent = if (isExplained) ({ Text(stringResource(type.about), style = cadranText(12.sp), maxLines = 2) }) else null,
                modifier = Modifier.weight(1f).fillMaxHeight().focusProperties { down = field }.then(if (type == chosen) chosenModifier else Modifier),
                colors = cadranListItemColors(),
                border = cadranListItemBorder(),
            )
        }
    }
}

/**
 * One text, dots once left when it holds a secret.
 *
 * @param types the chosen type, above the [initial] field; null when the type is not asked.
 */
@Composable
private fun EntryField(
    form: SourceForm,
    field: SourceField,
    initial: Boolean,
    last: Boolean,
    types: FocusRequester?,
    onSubmit: () -> Unit,
    modifier: Modifier,
) {
    val focusManager = LocalFocusManager.current
    // Between fields, by their order, and up to the chosen type: Compose measures from the cursor, on the left,
    // where the button under the next field or the first type would win.
    fun down(): Boolean = focusManager.moveFocus(if (last) FocusDirection.Down else FocusDirection.Next)
    fun up(): Boolean = when {
        !initial -> focusManager.moveFocus(FocusDirection.Previous)
        types != null -> types.requestFocus()
        // Nothing is above the first field: measured from it, a saved source higher on the right would pass for it.
        else -> true
    }
    val imeAction = if (last) ImeAction.Go else ImeAction.Next
    val isName = field == SourceField.NAME
    RemoteTextField(
        form[field], stringResource(field.labelFor(form.type)), ::up, ::down,
        onAction = { if (last) onSubmit() else down() },
        keyboard = if (isName) {
            // Words of the user's own, which the keyboard may help with.
            KeyboardOptions(KeyboardCapitalization.Sentences, keyboardType = KeyboardType.Text, imeAction = imeAction)
        } else {
            KeyboardOptions(
                autoCorrectEnabled = false,
                // The keyboard neither suggests nor learns what a password field holds, here a readable one.
                keyboardType = if (field in ADDRESSES) KeyboardType.Uri else KeyboardType.PasswordVisible,
                imeAction = imeAction,
            )
        },
        modifier = modifier.testTag(field.tag),
        hidesOnceLeft = form.hides(field),
        inputTransformation = if (isName) NAME_LENGTH else null,
    )
}

@Composable
private fun SavedSources(saved: List<SavedSource>, asked: String?, onOpen: (String) -> Unit, onManage: () -> Unit) {
    val sources = remember { FocusRequester() }
    Column(
        // From the form, whatever the height of what is left: to the sources, not to the button under them.
        Modifier.width(SAVED_WIDTH).focusProperties { onEnter = { sources.requestFocus() } }.focusGroup(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(Res.string.source_saved), style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.weight(1f, fill = false).focusRequester(sources), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(saved, key = { it.id }) { source ->
                ListItem(
                    selected = source.id == asked,
                    onClick = { onOpen(source.id) },
                    headlineContent = { Text(source.name, maxLines = 1) },
                    supportingContent = source.aside?.let { aside -> { Text(stringResource(aside.text), style = cadranText(12.sp)) } },
                    colors = cadranListItemColors(),
                    border = cadranListItemBorder(),
                )
            }
        }
        // Round as the others on one line; on several, the ends of its texts stay within its corners.
        Button(onManage, shape = ButtonDefaults.shape(RoundedCornerShape(20.dp)), colors = cadranButtonColors()) { Text(stringResource(Res.string.sources_manage)) }
    }
}

/** How far the step is, or why it ended. */
@Composable
private fun Status(state: SourceState.Editing) {
    // Under the button, which has the remote: below the screen where the fields fill it.
    val place = remember { BringIntoViewRequester() }
    val isLoading = state.progress != null
    // Not at each channel that comes: the user may be looking above.
    LaunchedEffect(isLoading, state.failure) { if (isLoading || state.failure != null) place.bringIntoView() }
    val spoken = Modifier.bringIntoViewRequester(place).semantics { liveRegion = LiveRegionMode.Polite }
    when (val progress = state.progress) {
        SourceProgress.Checking -> Text(stringResource(Res.string.source_checking), spoken)
        is SourceProgress.Importing -> {
            val count = progress.channels
            Text(if (count == 0) stringResource(Res.string.source_waiting) else pluralStringResource(Res.plurals.channels_received, count, LocalFormats.current.number(count)), spoken)
        }
        null -> Unit
    }
    val failure = state.failure ?: return
    val reason = translatedMessage(failure) { environment ->
        when (failure) {
            is SourceFailure.Failed -> loadFailureMessage(failure.cause, environment)
            is SourceFailure.NoChannel -> emptyListMessage(environment)
        }
    }
    Text(reason, spoken, color = MaterialTheme.colorScheme.error)
    val skipped = (failure as? SourceFailure.NoChannel)?.skipped ?: 0
    if (skipped > 0) Text(pluralStringResource(Res.plurals.channels_skipped, skipped, LocalFormats.current.number(skipped)))
}

/** Why the app does not open it by itself. */
private val SetAside.text: StringResource
    get() = when (this) {
        SetAside.WaitsItsTurn -> Res.string.source_waits_turn
        SetAside.StorageAway -> Res.string.source_storage_away
        SetAside.AddressRefused -> Res.string.source_address_refused
        SetAside.Shrunk -> Res.string.sources_shrunk
        is SetAside.Failed -> why.listText
    }

private val SAVED_WIDTH = 240.dp

private val NAME_LENGTH = InputTransformation.maxLength(SourceSetup.MAX_NAME_LENGTH)

private val ADDRESSES = setOf(SourceField.LIST_URL, SourceField.SERVER, SourceField.PORTAL)

internal val SourceType.label: StringResource
    get() = when (this) {
        SourceType.M3U -> Res.string.source_type_m3u
        SourceType.XTREAM -> Res.string.source_type_xtream
        SourceType.STALKER -> Res.string.source_type_stalker
    }

private val SourceType.about: StringResource
    get() = when (this) {
        SourceType.M3U -> Res.string.source_type_m3u_about
        SourceType.XTREAM -> Res.string.source_type_xtream_about
        SourceType.STALKER -> Res.string.source_type_stalker_about
    }

/** A list is no account: its name is named otherwise. */
private fun SourceField.labelFor(type: SourceType): StringResource =
    when (this) {
        SourceField.LIST_URL -> Res.string.source_address_label
        SourceField.SERVER -> Res.string.source_server_label
        SourceField.USERNAME -> Res.string.source_username_label
        SourceField.PASSWORD -> Res.string.source_password_label
        SourceField.PORTAL -> Res.string.source_portal_label
        SourceField.MAC -> Res.string.source_mac_label
        SourceField.SERIAL_NUMBER -> Res.string.source_serial_label
        SourceField.NAME -> if (type == SourceType.M3U) Res.string.source_list_name_label else Res.string.source_name_label
    }
