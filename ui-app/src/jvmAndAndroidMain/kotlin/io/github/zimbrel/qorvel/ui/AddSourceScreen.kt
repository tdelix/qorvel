package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_see_channels
import io.github.zimbrel.qorvel.resources.app_source_added
import io.github.zimbrel.qorvel.resources.app_source_note
import io.github.zimbrel.qorvel.resources.channels_received
import io.github.zimbrel.qorvel.resources.channels_skipped
import io.github.zimbrel.qorvel.resources.source_address_label
import io.github.zimbrel.qorvel.resources.source_cancel
import io.github.zimbrel.qorvel.resources.source_checking
import io.github.zimbrel.qorvel.resources.source_list_name_label
import io.github.zimbrel.qorvel.resources.source_load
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
import io.github.zimbrel.qorvel.resources.source_title
import io.github.zimbrel.qorvel.resources.source_type_m3u
import io.github.zimbrel.qorvel.resources.source_type_stalker
import io.github.zimbrel.qorvel.resources.source_type_xtream
import io.github.zimbrel.qorvel.resources.source_username_label
import io.github.zimbrel.qorvel.resources.source_waiting
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceFailure
import io.github.zimbrel.qorvel.tv.sources.SourceFlow
import io.github.zimbrel.qorvel.tv.sources.SourceForm
import io.github.zimbrel.qorvel.tv.sources.SourceProgress
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.ui.text.emptyListMessage
import io.github.zimbrel.qorvel.tv.ui.text.loadFailureMessage
import io.github.zimbrel.qorvel.tv.ui.text.translatedMessage
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The sources of the phone, the tablet and the desktop: the form to add one, or to ask the secrets of a saved one again, over the
 * [flow] the TV uses. [onSeeChannels] goes to the channels once a source is added. Nothing typed is kept anywhere but in the form.
 */
@Composable
fun SourceFlowScreen(flow: SourceFlow, onSeeChannels: () -> Unit, modifier: Modifier = Modifier) {
    val state by flow.state.collectAsState()
    when (val now = state) {
        SourceState.Opening -> PreparingScreen(modifier)
        is SourceState.Unavailable -> UpdateFailedScreen(flow::retry, modifier)
        is SourceState.Editing -> if (now.progress == null) SourceForm(now, flow, modifier) else SourceProgressScreen(now.progress, flow::cancel, modifier)
        is SourceState.Watching -> SourceAddedScreen(now.skipped, onSeeChannels, modifier)
    }
}

@Composable
private fun SourceForm(state: SourceState.Editing, flow: SourceFlow, modifier: Modifier) {
    val form = state.form
    val wide = rememberWindowSizeClass().width != WidthClass.COMPACT
    Row(modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        // A new form is a new screen: its fields start empty, its scroll starts over.
        androidx.compose.runtime.key(form) {
            Column(Modifier.weight(1f).widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val (title, message) = when {
                    form.renewed == null -> Res.string.source_title to null
                    form.isMoved -> Res.string.source_move_title to Res.string.source_move_message
                    else -> Res.string.source_secrets_title to Res.string.source_secrets_message
                }
                Heading(stringResource(title))
                form.renewed?.let { renewed -> message?.let { Line(stringResource(it, renewed.name)) } }
                if (state.memoryOnly) Line(stringResource(Res.string.source_memory_only), LocalUiAppColors.current.accent)
                if (form.renewed == null) TypeChoice(form)
                form.fields.forEachIndexed { index, field -> Field(form, field, last = index == form.fields.lastIndex, onGo = flow::submit) }
                Failure(state)
                Button(stringResource(Res.string.source_load), flow::submit, Modifier.fillMaxWidth())
                Line(stringResource(Res.string.app_source_note), CadranColors.TextSecondary, 13)
                if (form.renewed == null) LaunchedEffect(Unit) { snapshotFlow { form.entry().typedHostName }.collect(form::followAddress) }
            }
        }
        if (wide && state.saved.isNotEmpty()) SavedSources(state, flow, Modifier.widthIn(max = 280.dp))
    }
}

@Composable
private fun SavedSources(state: SourceState.Editing, flow: SourceFlow, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Heading(stringResource(Res.string.source_saved), 16)
        state.saved.forEach { source ->
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { flow.open(source.id) }, contentAlignment = Alignment.CenterStart) {
                // A name the user typed, or a host: isolated, so that its direction never reorders what is around it.
                BasicText(providerName(source.name), style = text(16, CadranColors.Text))
            }
        }
    }
}

@Composable
private fun TypeChoice(form: SourceForm) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SourceType.entries.forEach { type ->
            val chosen = form.type == type
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND)
                    .border(1.dp, if (chosen) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
                    .selectable(chosen, role = Role.RadioButton) { form.type = type }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { BasicText(stringResource(type.label()), style = text(16, CadranColors.Text, if (chosen) FontWeight.Bold else FontWeight.Normal)) }
        }
    }
}

@Composable
private fun Field(form: SourceForm, field: SourceField, last: Boolean, onGo: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val hidden = !focused && form.hides(field)
    val isName = field == SourceField.NAME
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(stringResource(field.label(form.type)), style = text(13, CadranColors.TextSecondary))
        BasicTextField(
            state = form[field],
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND).border(1.dp, if (focused) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
                .onFocusChanged { focused = it.isFocused }.padding(horizontal = 12.dp, vertical = 12.dp),
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = text(16, CadranColors.Text),
            cursorBrush = SolidColor(LocalUiAppColors.current.accent),
            inputTransformation = if (isName) InputTransformation.maxLength(SourceSetup.MAX_NAME_LENGTH) else null,
            // What may be a secret shows as dots once left, as on the TV: an address may carry credentials.
            outputTransformation = if (hidden) OutputTransformation { replace(0, length, "•".repeat(length)) } else null,
            keyboardOptions = if (isName) {
                KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, keyboardType = KeyboardType.Text, imeAction = if (last) ImeAction.Go else ImeAction.Next)
            } else {
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = if (field in ADDRESSES) KeyboardType.Uri else KeyboardType.Password,
                    imeAction = if (last) ImeAction.Go else ImeAction.Next,
                )
            },
            onKeyboardAction = KeyboardActionHandler { perform -> if (last) onGo() else perform() },
        )
    }
}

@Composable
private fun Failure(state: SourceState.Editing) {
    val failure = state.failure ?: return
    val reason = translatedMessage(failure) { environment ->
        when (failure) {
            is SourceFailure.Failed -> loadFailureMessage(failure.cause, environment)
            is SourceFailure.NoChannel -> emptyListMessage(environment)
        }
    }
    Line(reason, ERROR, 15, Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
    val skipped = (failure as? SourceFailure.NoChannel)?.skipped ?: 0
    if (skipped > 0) Line(pluralStringResource(Res.plurals.channels_skipped, skipped, LocalUiFormats.current.number(skipped)))
}

/** The list is received: what is known of it, and the way out. Nothing here opens a channel. */
@Composable
internal fun SourceProgressScreen(progress: SourceProgress, onCancel: () -> Unit, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val line = when (progress) {
            SourceProgress.Checking -> stringResource(Res.string.source_checking)
            is SourceProgress.Importing ->
                if (progress.channels == 0) stringResource(Res.string.source_waiting) else pluralStringResource(Res.plurals.channels_received, progress.channels, LocalUiFormats.current.number(progress.channels))
        }
        BasicText(line, style = text(18, CadranColors.Text, FontWeight.Bold), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Button(stringResource(Res.string.source_cancel), onCancel)
    }
}

@Composable
internal fun SourceAddedScreen(skipped: Int, onSeeChannels: () -> Unit, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Heading(stringResource(Res.string.app_source_added))
        if (skipped > 0) Line(pluralStringResource(Res.plurals.channels_skipped, skipped, LocalUiFormats.current.number(skipped)))
        Button(stringResource(Res.string.app_see_channels), onSeeChannels)
    }
}

@Composable
private fun Button(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).background(LocalUiAppColors.current.accent, ROUND).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(label, style = text(16, CadranColors.OnAccent, FontWeight.Bold)) }
}

@Composable
private fun Heading(label: String, size: Int = 22) =
    BasicText(label, style = text(size, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })

@Composable
private fun Line(label: String, color: androidx.compose.ui.graphics.Color = CadranColors.TextSecondary, size: Int = 15, modifier: Modifier = Modifier) =
    BasicText(label, style = text(size, color), modifier = modifier)

@Composable
private fun text(size: Int, color: androidx.compose.ui.graphics.Color, weight: FontWeight = FontWeight.Normal) =
    TextStyle(color = color, fontSize = size.sp, fontWeight = weight, fontFamily = LocalUiAppFont.current)

private val ROUND = RoundedCornerShape(10.dp)
private val ERROR = androidx.compose.ui.graphics.Color(0xFFF0686C)
private val ADDRESSES = setOf(SourceField.LIST_URL, SourceField.SERVER, SourceField.PORTAL)

private fun SourceType.label(): StringResource = when (this) {
    SourceType.M3U -> Res.string.source_type_m3u
    SourceType.XTREAM -> Res.string.source_type_xtream
    SourceType.STALKER -> Res.string.source_type_stalker
}

private fun SourceField.label(type: SourceType): StringResource = when (this) {
    SourceField.LIST_URL -> Res.string.source_address_label
    SourceField.SERVER -> Res.string.source_server_label
    SourceField.USERNAME -> Res.string.source_username_label
    SourceField.PASSWORD -> Res.string.source_password_label
    SourceField.PORTAL -> Res.string.source_portal_label
    SourceField.MAC -> Res.string.source_mac_label
    SourceField.SERIAL_NUMBER -> Res.string.source_serial_label
    SourceField.NAME -> if (type == SourceType.M3U) Res.string.source_list_name_label else Res.string.source_name_label
}
