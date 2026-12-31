package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.BackupWork
import io.github.zimbrel.qorvel.tv.vault.Said
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.settings.ROUND
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the user has to know, read aloud as it changes. */
@Composable
internal fun Told(what: String) = BasicText(what, Modifier.said(), style = text(15, CadranColors.Text))

@Composable
internal fun Going(what: StringResource) = BasicText(stringResource(what), Modifier.said(), style = text(15, CadranColors.TextSecondary))

@Composable
internal fun Help(what: String) = BasicText(what, style = text(14, CadranColors.TextSecondary))

@Composable
internal fun Fault(what: String) = BasicText(what, Modifier.said(), style = text(15, ERROR))

@Composable
internal fun WhatIsSaid(work: BackupWork) = WhatIsSaid(work.said)

@Composable
internal fun WhatIsSaid(all: List<Said>) = all.forEach { said -> stringResource(said.text, said.with).let { if (said.isFault) Fault(it) else Told(it) } }

@Composable
internal fun Busy() = Told(stringResource(Res.string.vault_backup_busy))

/** Side by side, and one under the other once they are too long. */
@Composable
internal fun Choices(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

internal fun Modifier.said() = semantics { liveRegion = LiveRegionMode.Polite }

/** From Android 14 on, only the services made for whoever cannot see are given it; before, any service that is on may read it. */
internal fun Modifier.secret() = semantics { isSensitiveData = true }

/** The address of the storage, or what it asks to keep a new vault: no keyboard is to learn either of them, and what is no address shows as dots once left. */
@Composable
internal fun StorageField(state: TextFieldState, label: String, isAddress: Boolean, isLast: Boolean, onGo: KeyboardActionHandler? = null) {
    var isFocused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(label, style = text(13, CadranColors.TextSecondary))
        BasicTextField(
            state = state,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND)
                .border(1.dp, if (isFocused) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
                .onFocusChanged { isFocused = it.isFocused }.semantics { contentDescription = label; isSensitiveData = !isAddress }.padding(12.dp),
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = text(16, CadranColors.Text),
            cursorBrush = SolidColor(LocalUiAppColors.current.accent),
            outputTransformation = if (isAddress || isFocused) null else OutputTransformation { replace(0, length, "•".repeat(length)) },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = if (isAddress) KeyboardType.Uri else KeyboardType.Password,
                imeAction = if (onGo != null) ImeAction.Go else if (isLast) ImeAction.Done else ImeAction.Next,
            ),
            onKeyboardAction = onGo,
        )
    }
}

private val ERROR = Color(0xFFF0686C)
