package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.vault.DeviceInvitation
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_add_again
import io.github.zimbrel.qorvel.resources.vault_add_ask
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_by_qr
import io.github.zimbrel.qorvel.resources.vault_add_code_help
import io.github.zimbrel.qorvel.resources.vault_add_once
import io.github.zimbrel.qorvel.resources.vault_add_qr_help
import io.github.zimbrel.qorvel.resources.vault_add_qr_only
import io.github.zimbrel.qorvel.resources.vault_add_qr_said
import io.github.zimbrel.qorvel.resources.vault_add_same
import io.github.zimbrel.qorvel.resources.vault_add_same_what
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_add_wait
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_same_help
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_devices_remove
import io.github.zimbrel.qorvel.resources.vault_restore_devices
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/**
 * The step [flow] is at. Back gives the attempt up.
 *
 * @param origin that of the storage, which whoever types the code has to give too.
 * @param onList to the devices, once it is over; [onRemove] takes out the one that has its place and no use of it.
 */
@Composable
internal fun AddDevicePane(flow: AddDeviceFlow, origin: String, onList: () -> Unit, onRemove: (device: String) -> Unit) = when (val step = flow.step) {
    AddStep.Ask -> Page(stringResource(Res.string.vault_add_start)) {
        Text(stringResource(Res.string.vault_add_ask), Modifier.said(), color = CadranColors.Text, style = cadranText(18.sp))
        Buttons {
            Button({ flow.show(isTyped = true) }, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_add_by_code)) }
            Button({ flow.show(isTyped = false) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_add_by_qr)) }
        }
        Help(stringResource(Res.string.vault_add_qr_only))
    }
    // A TV reads no code: it has no camera.
    AddStep.Busy, is AddStep.Scanning, is AddStep.Answering -> Busy()
    is AddStep.Showing -> Code(step.invitation, origin.removePrefix("https://"))
    is AddStep.Comparing -> key(step) { Compare(step, flow) }
    is AddStep.Over -> Over(step, flow, onList, onRemove)
}

@Composable
private fun Code(invitation: DeviceInvitation, address: String) {
    val qrCode = invitation.qrCode
    if (qrCode == null) return Page(stringResource(Res.string.vault_add_start)) {
        Text(stringResource(Res.string.vault_add_code_help, address), color = CadranColors.Text, style = cadranText(15.sp))
        CodeInSight(invitation.shortCode.orEmpty())
        Wait()
    }
    Row(Modifier.padding(start = 64.dp, top = 90.dp, end = 24.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
        QrCode(qrCode, stringResource(Res.string.vault_add_qr_said), QR_SIDE)
        Lines(Modifier.widthIn(max = 460.dp)) {
            Text(stringResource(Res.string.vault_add_start), color = CadranColors.Text, style = cadranTitle(30.sp))
            Text(stringResource(Res.string.vault_add_qr_help), color = CadranColors.Text, style = cadranText(15.sp))
            Wait()
        }
    }
}

@Composable
private fun Wait() {
    Help(stringResource(Res.string.vault_add_once))
    Text(stringResource(Res.string.vault_add_wait), Modifier.said().focusedFirst().focusable(), color = CadranColors.TextSecondary, style = cadranText(15.sp))
}

/** The remote is on the no: a yes is not to be given by an OK too many. */
@Composable
private fun Compare(step: AddStep.Comparing, flow: AddDeviceFlow) = Page(stringResource(Res.string.vault_add_start)) {
    step.why?.let { Fault(stringResource(it)) }
    Text(stringResource(Res.string.vault_add_same, step.device.name), Modifier.said(), color = CadranColors.Text, style = cadranText(18.sp))
    ComparedCode(step.device.code)
    Text(stringResource(Res.string.vault_add_same_what), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    Help(stringResource(Res.string.vault_code_same_help))
    Buttons {
        Button(flow::disagree, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_code_no)) }
        Button(flow::agree, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_code_yes)) }
    }
}

@Composable
private fun Over(step: AddStep.Over, flow: AddDeviceFlow, onList: () -> Unit, onRemove: (String) -> Unit) = Page(stringResource(Res.string.vault_add_start)) {
    for (said in step.said) {
        val text = stringResource(said.text, said.with)
        if (said.isFault) Fault(text) else Text(text, Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    }
    Buttons {
        val half = step.added?.takeIf { step.isHalf }
        if (half != null) Button({ onRemove(half) }, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_devices_remove)) }
        if (step.canBeginAgain) Button({ flow.again() }, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_add_again)) }
        Button(onList, if (half == null && !step.canBeginAgain) Modifier.focusedFirst() else Modifier, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_restore_devices)) }
    }
}

private val QR_SIDE = 290.dp
