package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_wait
import io.github.zimbrel.qorvel.resources.vault_restore_in_place
import io.github.zimbrel.qorvel.resources.vault_scan_agree
import io.github.zimbrel.qorvel.resources.vault_scan_agree_help
import io.github.zimbrel.qorvel.resources.vault_scan_agree_yes
import io.github.zimbrel.qorvel.resources.vault_scan_member_help
import io.github.zimbrel.qorvel.resources.vault_storage_by_code
import io.github.zimbrel.qorvel.resources.vault_storage_return
import io.github.zimbrel.qorvel.resources.vault_words_try
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.ui.LocalQrReader
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import org.jetbrains.compose.resources.stringResource

/** The QR code of a device of the vault, whether to go where it leads, then the code that both show, which the user of the other device alone answers for. Back gives the attempt up. */
@Composable
internal fun ScanStep(flow: StorageFlow) {
    val met = flow.met
    val reader = LocalQrReader.current
    val leadsTo = flow.leadsTo
    when {
        met != null && flow.work.isBusy -> {
            Code(met.code)
            Busy()
            Help(stringResource(Res.string.vault_code_wait))
        }
        // The network failed on the way, and the other device is there still.
        met != null -> {
            WhatIsSaid(flow.work)
            Code(met.code)
            GuideButton(stringResource(Res.string.vault_words_try), isMain = true, flow::agree)
        }
        leadsTo != null -> Agree(leadsTo, flow)
        reader != null -> {
            if (flow.goal == StorageGoal.JOIN_IN_PLACE) Told(stringResource(Res.string.vault_restore_in_place))
            if (flow.goal == StorageGoal.RETURN) Told(stringResource(Res.string.vault_storage_return))
            val help = stringResource(Res.string.vault_scan_member_help, stringResource(Res.string.settings_vault), stringResource(Res.string.vault_add_start))
            val wrong = flow.work.said.lastOrNull()?.let { stringResource(it.text, it.with) }
            ScanPage(reader, help, wrong, flow::read, stringResource(Res.string.vault_storage_by_code), flow.work.isBusy, onShortCode = { flow.back() })
        }
    }
}

/** Nothing went to [origin] yet. The no is what stands out: a yes is not to be given by a touch too many. */
@Composable
private fun Agree(origin: String, flow: StorageFlow) {
    BasicText(stringResource(Res.string.vault_scan_agree), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
    InSight(origin.removePrefix("https://"), size = 24)
    if (flow.work.isBusy) return Busy()
    Help(stringResource(Res.string.vault_scan_agree_help))
    if (flow.goal == StorageGoal.JOIN_IN_PLACE) Told(stringResource(Res.string.vault_restore_in_place))
    if (flow.goal == StorageGoal.RETURN) Told(stringResource(Res.string.vault_storage_return))
    Choices {
        GuideButton(stringResource(Res.string.vault_code_no), isMain = true) { flow.back() }
        GuideButton(stringResource(Res.string.vault_scan_agree_yes), isMain = false, flow::goThere)
    }
}
