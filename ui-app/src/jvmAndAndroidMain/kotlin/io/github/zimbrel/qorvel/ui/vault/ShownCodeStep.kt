package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_wait
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_restore_in_place
import io.github.zimbrel.qorvel.resources.vault_scan_start
import io.github.zimbrel.qorvel.resources.vault_shown_about
import io.github.zimbrel.qorvel.resources.vault_shown_address_about
import io.github.zimbrel.qorvel.resources.vault_shown_again
import io.github.zimbrel.qorvel.resources.vault_shown_answered
import io.github.zimbrel.qorvel.resources.vault_shown_other
import io.github.zimbrel.qorvel.resources.vault_shown_said
import io.github.zimbrel.qorvel.resources.vault_shown_same
import io.github.zimbrel.qorvel.resources.vault_shown_same_help_here
import io.github.zimbrel.qorvel.resources.vault_shown_type
import io.github.zimbrel.qorvel.resources.vault_shown_wait
import io.github.zimbrel.qorvel.resources.vault_storage_address
import io.github.zimbrel.qorvel.resources.vault_storage_next
import io.github.zimbrel.qorvel.resources.vault_storage_return
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.QrCode
import io.github.zimbrel.qorvel.tv.vault.QrToRead
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.tv.vault.StorageStep
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import org.jetbrains.compose.resources.stringResource

/** The QR code of this device, the address of the storage if the phone that read it shows one, then the code that both show. Back gives the attempt up. */
@Composable
internal fun ShownCodeStep(flow: StorageFlow) {
    val met = flow.met
    val shown = flow.shown
    when {
        flow.work.isBusy -> {
            // The other device has the next word. Its user may still have to compare it.
            met?.let { Code(it.code) }
            Busy()
            if (met != null || flow.step == StorageStep.SHOWN_ADDRESS) Help(stringResource(Res.string.vault_code_wait))
        }
        met != null -> Compare(met.code, flow)
        shown == null -> Over(flow)
        flow.step == StorageStep.SHOWN_ADDRESS -> Address(flow)
        else -> Shown(shown, flow)
    }
}

/** The screen stays on: the user has the phone in hand, and a code is given up with the screen. */
@Composable
private fun Shown(code: QrToRead, flow: StorageFlow) = Column(Modifier.keepScreenOn(), Arrangement.spacedBy(12.dp)) {
    val isAnswered = code.isAnswered.collectAsState().value
    WhatIsSaid(flow.work)
    InPlaceOf(flow.goal)
    Told(stringResource(Res.string.vault_shown_about, stringResource(Res.string.settings_vault), stringResource(Res.string.vault_add_start), stringResource(Res.string.vault_scan_start)))
    QrCode(code.text, stringResource(Res.string.vault_shown_said), QR_SIDE)
    Going(if (isAnswered) Res.string.vault_shown_answered else Res.string.vault_shown_wait)
    // Nothing else is to be done with a code that serves already.
    if (!isAnswered) Choices {
        GuideButton(stringResource(Res.string.vault_shown_type), isMain = false, flow::typeAddress)
        GuideButton(stringResource(Res.string.vault_shown_other), isMain = false, flow::leaveCode)
    }
}

@Composable
private fun Address(flow: StorageFlow) {
    WhatIsSaid(flow.work)
    Told(stringResource(Res.string.vault_shown_address_about))
    StorageField(flow.address, stringResource(Res.string.vault_storage_address), isAddress = true, isLast = true, onGo = KeyboardActionHandler { flow.meetThere() })
    GuideButton(stringResource(Res.string.vault_storage_next), isMain = true, flow::meetThere)
}

@Composable
private fun Over(flow: StorageFlow) {
    WhatIsSaid(flow.work)
    Choices {
        GuideButton(stringResource(Res.string.vault_shown_again), isMain = true) { flow.showCode() }
        GuideButton(stringResource(Res.string.vault_shown_other), isMain = false, flow::leaveCode)
    }
}

/** The no is what stands out: a yes is not to be given by a touch too many. */
@Composable
private fun Compare(code: String, flow: StorageFlow) {
    WhatIsSaid(flow.work)
    Code(code)
    BasicText(stringResource(Res.string.vault_shown_same), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
    Help(stringResource(Res.string.vault_shown_same_help_here))
    InPlaceOf(flow.goal)
    Choices {
        GuideButton(stringResource(Res.string.vault_code_no), isMain = true, flow::disagree)
        GuideButton(stringResource(Res.string.vault_code_yes), isMain = false, flow::agree)
    }
}

/** What becomes of the vault that this device had. */
@Composable
private fun InPlaceOf(goal: StorageGoal) {
    if (goal == StorageGoal.JOIN_IN_PLACE) Told(stringResource(Res.string.vault_restore_in_place))
    if (goal == StorageGoal.RETURN) Told(stringResource(Res.string.vault_storage_return))
}

/** Read from an arm away. */
private val QR_SIDE = 320.dp
