package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.vault_check_again
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_check_erase
import io.github.zimbrel.qorvel.resources.vault_check_help
import io.github.zimbrel.qorvel.resources.vault_check_wrong
import io.github.zimbrel.qorvel.resources.vault_guide_title
import io.github.zimbrel.qorvel.resources.vault_leave_about
import io.github.zimbrel.qorvel.resources.vault_leave_ask
import io.github.zimbrel.qorvel.resources.vault_new_about
import io.github.zimbrel.qorvel.resources.vault_new_aloud
import io.github.zimbrel.qorvel.resources.vault_new_backup
import io.github.zimbrel.qorvel.resources.vault_new_failed
import io.github.zimbrel.qorvel.resources.vault_new_loss
import io.github.zimbrel.qorvel.resources.vault_new_paper
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_new_void
import io.github.zimbrel.qorvel.resources.vault_none_next
import io.github.zimbrel.qorvel.resources.vault_restore_start
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_title
import io.github.zimbrel.qorvel.resources.vault_word_next
import io.github.zimbrel.qorvel.resources.vault_word_once
import io.github.zimbrel.qorvel.resources.vault_word_place
import io.github.zimbrel.qorvel.resources.vault_word_previous
import io.github.zimbrel.qorvel.resources.vault_word_written
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/** The step [flow] is at. The remote is on what goes on from there; Back and Left are the screen's. [onRestore] null: no vault can be taken back here; [onStorage]: that of the other devices is joined there, null where nothing leads to it; [onGuide] to how the devices are linked, null as well. */
@Composable
internal fun NewVaultPane(flow: NewVaultFlow, onRestore: (() -> Unit)?, onStorage: (() -> Unit)?, onClose: () -> Unit, onGuide: (() -> Unit)? = null) = when (val step = flow.step) {
    is NewVaultStep.Before -> Before(step.wereShown, flow::show, onRestore, onStorage, onGuide)
    is NewVaultStep.Word -> Word(step.place, flow)
    is NewVaultStep.Check -> Check(step, flow)
    is NewVaultStep.Leaving -> Leaving(Res.string.vault_leave_ask, Res.string.vault_leave_about, flow::stay, flow::restart)
    NewVaultStep.Failed -> Failed(onClose)
    // The screen says that there is one.
    NewVaultStep.Made -> Unit
}

@Composable
private fun Before(wereShown: Boolean, onShow: () -> Unit, onRestore: (() -> Unit)?, onStorage: (() -> Unit)?, onGuide: (() -> Unit)?) = Lines(
    // Everything it says holds on the screen with what the remote is on, in larger texts too.
    if (LocalDensity.current.fontScale > 1f) Modifier.padding(start = 235.dp, top = 22.dp).widthIn(max = 620.dp) else Modifier.padding(start = 235.dp, top = 90.dp).widthIn(max = 520.dp),
) {
    Text(stringResource(Res.string.vault_title), color = CadranColors.Text, style = cadranTitle(30.sp))
    if (wereShown) Text(stringResource(Res.string.vault_new_void), Modifier.said(), color = MaterialTheme.colorScheme.error, style = cadranText(15.sp))
    if (onStorage != null) Text(stringResource(Res.string.vault_none_next), color = CadranColors.Text, style = cadranText(15.sp))
    // Nothing is said of a backup where none can be taken back.
    Help(listOfNotNull(stringResource(Res.string.vault_new_about), if (onRestore != null) stringResource(Res.string.vault_new_backup) else null).joinToString(" "))
    Text(stringResource(Res.string.vault_new_loss), color = CadranColors.Text, style = cadranText(15.sp))
    Help(stringResource(Res.string.vault_new_paper))
    ReadAloud()
    Buttons {
        Button(onShow, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_new_start)) }
        if (onStorage != null) Button(onStorage, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_storage_join)) }
        if (onRestore != null) Button(onRestore, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_restore_start)) }
        if (onGuide != null) Button(onGuide, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_guide_title)) }
    }
}

/** For whoever has the screen read; the reader may be turned on with the words already there. */
@Composable
private fun ReadAloud() {
    if (rememberIsReadAloud()) Text(stringResource(Res.string.vault_new_aloud), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
}

@Composable
private fun Failed(onClose: () -> Unit) = Lines(Modifier.padding(start = 235.dp, top = 150.dp).widthIn(max = 480.dp)) {
    Text(stringResource(Res.string.vault_title), color = CadranColors.Text, style = cadranTitle(30.sp))
    Text(stringResource(Res.string.vault_new_failed), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(15.sp))
    Button(onClose, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_close)) }
}

@Composable
private fun Word(place: Int, flow: NewVaultFlow) = BesideDial(place, isLit = { it <= place }) {
    Column {
        Text(stringResource(Res.string.vault_word_place, place, flow.count), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(18.sp))
        // In reach of the remote for whoever has the screen read: it is never said unless it is asked for.
        Text(flow.wordAt(place), Modifier.secret().focusable(), color = CadranColors.Text, style = cadranTitle(48.sp))
    }
    Help(stringResource(Res.string.vault_word_once))
    Buttons {
        val isLast = place == flow.count
        // The other button goes with the first word, and would take the remote with it.
        Button(flow::next, Modifier.focusedFirst(place > 1), colors = cadranButtonColors()) {
            Text(stringResource(if (isLast) Res.string.vault_word_written else Res.string.vault_word_next))
        }
        if (place > 1) Button({ flow.back() }, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_word_previous)) }
    }
    ReadAloud()
}

@Composable
private fun Check(step: NewVaultStep.Check, flow: NewVaultFlow) = BesideDial(step.place, isLit = { it in step.asked.take(step.given.size) }) {
    Text(stringResource(Res.string.vault_check_ask, step.place), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(18.sp))
    WordKeys(step.letters, turn = listOf(step.asked, step.given.size), flow::type, flow::choose)
    Buttons {
        Button(flow::erase, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_check_erase)) }
        Button(flow::showAgain, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_check_again)) }
    }
    if (step.wasWrong) {
        Text(stringResource(Res.string.vault_check_wrong), Modifier.said(), color = MaterialTheme.colorScheme.error, style = cadranText(15.sp))
    } else {
        Help(stringResource(Res.string.vault_check_help))
    }
    ReadAloud()
}
