package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.vault.ShortCodes
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_backup_busy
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
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The short code of a device of the vault, then the code that both show. The remote is on what goes on from there; Back gives the attempt up. */
@Composable
internal fun ShortCodePane(flow: StorageFlow) {
    val met = flow.met
    when {
        flow.work.isBusy -> Waiting(met?.code)
        met != null -> Compare(met.code, flow, Res.string.vault_code_same, Res.string.vault_code_same_help)
        else -> Typing(flow)
    }
}

@Composable
private fun Typing(flow: StorageFlow) = Page {
    WhatIsSaid(flow.work)
    Text(stringResource(Res.string.vault_code_ask), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(18.sp))
    Text(flow.shortCode.padEnd(ShortCodes.LENGTH, '·').chunked(ShortCodes.GROUP).joinToString(" "), Modifier.secret(), color = CadranColors.Text, style = cadranTitle(30.sp))
    // The keyboard of the device could put other characters in the place of these.
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ShortCodes.CHARACTERS.chunked(IN_A_ROW).forEachIndexed { row, characters ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                characters.forEachIndexed { index, character ->
                    val first = if (row == 0 && index == 0) Modifier.focusedFirst() else Modifier
                    Button({ flow.type(character) }, first.size(KEY_WIDTH, KEY_HEIGHT), contentPadding = PaddingValues(0.dp), colors = cadranButtonColors()) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text("$character", style = cadranText(15.sp)) }
                    }
                }
            }
        }
    }
    Button(flow::erase, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_check_erase)) }
    Help(stringResource(Res.string.vault_code_help, stringResource(Res.string.settings_vault), stringResource(Res.string.vault_add_start), stringResource(Res.string.vault_add_by_code)), size = 13)
}

/** The other device has the next word. Its user may still have to compare [code]. */
@Composable
internal fun Waiting(code: String?) = Page {
    if (code != null) ComparedCode(code)
    Text(stringResource(Res.string.vault_backup_busy), Modifier.said().focusedFirst().focusable(), color = CadranColors.Text, style = cadranText(18.sp))
    Help(stringResource(Res.string.vault_code_wait))
}

/** What is [ask]ed of the code, and what [help]s to answer. The remote is on the no: a yes is not to be given by an OK too many. */
@Composable
internal fun Compare(code: String, flow: StorageFlow, ask: StringResource, help: StringResource) = Page {
    WhatIsSaid(flow.work)
    ComparedCode(code)
    Text(stringResource(ask), Modifier.said(), color = CadranColors.Text, style = cadranText(18.sp))
    Help(stringResource(help))
    if (flow.goal == StorageGoal.JOIN_IN_PLACE) Told(Res.string.vault_restore_in_place)
    if (flow.goal == StorageGoal.RETURN) Told(Res.string.vault_storage_return)
    Buttons {
        Button(flow::disagree, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_code_no)) }
        Button(flow::agree, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_code_yes)) }
    }
}

@Composable
internal fun ComparedCode(code: String) = CodeInSight(code.chunked(HALF).joinToString(" "))

/** In reach of the remote for whoever has the screen read: it is never said unless it is asked for. Its groups stay in their order where texts go from right to left. */
@Composable
internal fun CodeInSight(code: String) =
    Text(code, Modifier.secret().focusable(), color = CadranColors.Text, style = cadranTitle(48.sp).copy(textDirection = TextDirection.Ltr))

private const val IN_A_ROW = 8
private const val HALF = 3
private val KEY_WIDTH = 46.dp
private val KEY_HEIGHT = 34.dp
