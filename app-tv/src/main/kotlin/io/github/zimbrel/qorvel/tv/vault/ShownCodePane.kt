package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_scan_start
import io.github.zimbrel.qorvel.resources.vault_shown_about
import io.github.zimbrel.qorvel.resources.vault_shown_address_about
import io.github.zimbrel.qorvel.resources.vault_shown_again
import io.github.zimbrel.qorvel.resources.vault_shown_answered
import io.github.zimbrel.qorvel.resources.vault_shown_other
import io.github.zimbrel.qorvel.resources.vault_shown_said
import io.github.zimbrel.qorvel.resources.vault_shown_same
import io.github.zimbrel.qorvel.resources.vault_shown_same_help
import io.github.zimbrel.qorvel.resources.vault_shown_type
import io.github.zimbrel.qorvel.resources.vault_shown_wait
import io.github.zimbrel.qorvel.resources.vault_storage_address
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_storage_next
import io.github.zimbrel.qorvel.tv.ui.RemoteTextField
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/** The QR code of this device, the address of the storage if the phone that read it shows one, then the code that both show. Back gives the attempt up. */
@Composable
internal fun ShownCodePane(flow: StorageFlow) {
    val met = flow.met
    val shown = flow.shown
    when {
        met != null && flow.work.isBusy -> Waiting(met.code)
        met != null -> Compare(met.code, flow, Res.string.vault_shown_same, Res.string.vault_shown_same_help)
        flow.work.isBusy -> if (flow.step == StorageStep.SHOWN_ADDRESS) Waiting(code = null) else Busy()
        shown == null -> Over(flow)
        flow.step == StorageStep.SHOWN_ADDRESS -> Address(flow)
        else -> key(shown) { Shown(shown, flow) }
    }
}

/** As large as the screen allows: it is read from the sofa. The remote is on what does nothing, for an OK too many to leave the code where it is. */
@Composable
private fun Shown(code: QrToRead, flow: StorageFlow) = Row(Modifier.padding(start = 48.dp, top = 76.dp, end = 24.dp), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
    val isAnswered by code.isAnswered.collectAsStateWithLifecycle()
    QrCode(code.text, stringResource(Res.string.vault_shown_said), QR_SIDE)
    Lines(Modifier) {
        Text(stringResource(Res.string.vault_storage_join), color = CadranColors.Text, style = cadranTitle(30.sp))
        WhatIsSaid(flow.work)
        Text(
            stringResource(Res.string.vault_shown_about, stringResource(Res.string.settings_vault), stringResource(Res.string.vault_add_start), stringResource(Res.string.vault_scan_start)),
            color = CadranColors.Text, style = cadranText(18.sp),
        )
        Text(
            stringResource(if (isAnswered) Res.string.vault_shown_answered else Res.string.vault_shown_wait), Modifier.said().focusedFirst(isAnswered).focusable(),
            color = CadranColors.TextSecondary, style = cadranText(15.sp),
        )
        // Nothing else is to be done with a code that serves already.
        if (!isAnswered) {
            Button(flow::typeAddress, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_shown_type)) }
            Button(flow::leaveCode, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_shown_other)) }
        }
    }
}

@Composable
private fun Address(flow: StorageFlow) = Page {
    val focus = LocalFocusManager.current
    WhatIsSaid(flow.work)
    Text(stringResource(Res.string.vault_shown_address_about), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    RemoteTextField(
        flow.address, stringResource(Res.string.vault_storage_address), onUp = { true }, onDown = { focus.moveFocus(FocusDirection.Next) }, onAction = flow::meetThere,
        keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        modifier = Modifier.focusedFirst(),
    )
    Button(flow::meetThere, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_next)) }
}

@Composable
private fun Over(flow: StorageFlow) = Page {
    WhatIsSaid(flow.work)
    Buttons {
        Button({ flow.showCode() }, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_shown_again)) }
        Button(flow::leaveCode, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_shown_other)) }
    }
}

private val QR_SIDE = 400.dp
