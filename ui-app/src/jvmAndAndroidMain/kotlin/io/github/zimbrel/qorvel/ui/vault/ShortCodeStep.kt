package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import io.github.zimbrel.qorvel.core.vault.ShortCodes
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_check_erase
import io.github.zimbrel.qorvel.resources.vault_code_ask
import io.github.zimbrel.qorvel.resources.vault_code_help
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_same
import io.github.zimbrel.qorvel.resources.vault_code_same_help
import io.github.zimbrel.qorvel.resources.vault_code_wait
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_restore_in_place
import io.github.zimbrel.qorvel.resources.vault_storage_return
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import org.jetbrains.compose.resources.stringResource

/** The short code of a device of the vault, then the code that both show. Back gives the attempt up. */
@Composable
internal fun ShortCodeStep(flow: StorageFlow) {
    val met = flow.met
    when {
        flow.work.isBusy -> {
            // The other device has the next word. Its user may still have to compare it.
            met?.let { Code(it.code) }
            Busy()
            Help(stringResource(Res.string.vault_code_wait))
        }
        met != null -> Compare(met.code, flow)
        else -> Typing(flow)
    }
}

@Composable
private fun Typing(flow: StorageFlow) = TypedKeys(turn = Unit, onErase = flow::erase, onEnter = {}, onCharacter = { typed -> typed.uppercaseChar().takeIf { it in ShortCodes.CHARACTERS }?.let(flow::type) }) {
    WhatIsSaid(flow.work)
    BasicText(stringResource(Res.string.vault_code_ask), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
    InSight(flow.shortCode.padEnd(ShortCodes.LENGTH, '·').chunked(ShortCodes.GROUP).joinToString(" "), size = 28)
    Characters(ShortCodes.CHARACTERS.asIterable(), leadsOn = { true }, flow::type)
    GuideButton(stringResource(Res.string.vault_check_erase), isMain = false, flow::erase)
    Help(stringResource(Res.string.vault_code_help, stringResource(Res.string.settings_vault), stringResource(Res.string.vault_add_start), stringResource(Res.string.vault_add_by_code)))
}

/** The no is what stands out: a yes is not to be given by a touch too many. */
@Composable
private fun Compare(code: String, flow: StorageFlow) {
    WhatIsSaid(flow.work)
    Code(code)
    BasicText(stringResource(Res.string.vault_code_same), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
    Help(stringResource(Res.string.vault_code_same_help))
    if (flow.goal == StorageGoal.JOIN_IN_PLACE) Told(stringResource(Res.string.vault_restore_in_place))
    if (flow.goal == StorageGoal.RETURN) Told(stringResource(Res.string.vault_storage_return))
    Choices {
        GuideButton(stringResource(Res.string.vault_code_no), isMain = true, flow::disagree)
        GuideButton(stringResource(Res.string.vault_code_yes), isMain = false, flow::agree)
    }
}

@Composable
internal fun Code(code: String) = InSight(code.chunked(HALF).joinToString(" "), size = 44)

/** Its groups stay in their order where texts go from right to left. */
@Composable
internal fun InSight(code: String, size: Int) = BasicText(code, Modifier.secret(), style = text(size, CadranColors.Text, FontWeight.ExtraBold).copy(textDirection = TextDirection.Ltr))

private const val HALF = 3
