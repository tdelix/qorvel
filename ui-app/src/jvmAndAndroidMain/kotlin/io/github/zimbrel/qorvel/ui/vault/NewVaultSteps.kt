package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.vault_all_about
import io.github.zimbrel.qorvel.resources.vault_all_away
import io.github.zimbrel.qorvel.resources.vault_all_copied
import io.github.zimbrel.qorvel.resources.vault_all_copy
import io.github.zimbrel.qorvel.resources.vault_all_kept
import io.github.zimbrel.qorvel.resources.vault_all_not_copied
import io.github.zimbrel.qorvel.resources.vault_all_others
import io.github.zimbrel.qorvel.resources.vault_all_ready
import io.github.zimbrel.qorvel.resources.vault_all_void
import io.github.zimbrel.qorvel.resources.vault_leave_about
import io.github.zimbrel.qorvel.resources.vault_leave_ask
import io.github.zimbrel.qorvel.resources.vault_leave_go
import io.github.zimbrel.qorvel.resources.vault_leave_stay
import io.github.zimbrel.qorvel.resources.vault_new_about
import io.github.zimbrel.qorvel.resources.vault_new_backup
import io.github.zimbrel.qorvel.resources.vault_new_failed
import io.github.zimbrel.qorvel.resources.vault_new_loss
import io.github.zimbrel.qorvel.resources.vault_new_show
import io.github.zimbrel.qorvel.resources.vault_new_storage
import io.github.zimbrel.qorvel.resources.vault_title
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.LeaveStep
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.settings.ROUND
import io.github.zimbrel.qorvel.ui.settings.SettingsPage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The making of a vault, over the page of the vault for as long as [flow] is open. Each step is a page. */
@Composable
internal fun NewVaultPage(flow: NewVaultFlow) {
    // Where the user was going when asked about the words; null when they only go back.
    var onward by remember { mutableStateOf<(() -> Unit)?>(null) }
    val back = {
        onward = null
        if (!flow.back()) flow.leave()
    }
    BackStep(isOpen = true, back)
    LeaveStep { go -> if (flow.asksToLeave()) onward = go else go() }
    val onStay = {
        onward = null
        flow.stay()
    }
    val onLeave = {
        val go = onward
        onward = null
        flow.restart()
        go?.invoke() ?: Unit
    }
    key(flow.step::class) { SettingsPage(stringResource(Res.string.vault_title), onClose = back) { NewVaultSteps(flow, onStay, onLeave) } }
}

@Composable
private fun NewVaultSteps(flow: NewVaultFlow, onStay: () -> Unit, onLeave: () -> Unit) = Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(12.dp)) {
    when (val step = flow.step) {
        is NewVaultStep.Before -> Before(step.wereShown, flow::show)
        NewVaultStep.Words -> Words(flow)
        NewVaultStep.Leaving -> Leaving(Res.string.vault_leave_ask, Res.string.vault_leave_about, onStay, onLeave)
        NewVaultStep.Failed -> {
            Told(stringResource(Res.string.vault_new_failed))
            GuideButton(stringResource(Res.string.guide_close), isMain = true, flow::leave)
        }
        // The page says that there is one.
        NewVaultStep.Made -> Unit
    }
}

@Composable
private fun Before(wereShown: Boolean, onShow: () -> Unit) {
    if (wereShown) Fault(stringResource(Res.string.vault_all_void))
    Help("${stringResource(Res.string.vault_new_about)} ${stringResource(Res.string.vault_new_backup)}")
    Told(stringResource(Res.string.vault_new_loss))
    Help(stringResource(Res.string.vault_new_storage))
    Help(stringResource(Res.string.vault_all_ready))
    GuideButton(stringResource(Res.string.vault_new_show), isMain = true, onShow)
}

/** Whoever has them on paper goes on as well: nothing tells whether they were kept but the user. */
@Composable
private fun Words(flow: NewVaultFlow) {
    // Forgotten as the vault is being made of them: what comes of it is told next.
    if (flow.words.isEmpty()) return Busy()
    Help(stringResource(Res.string.vault_all_about))
    AllWords(flow.words)
    if (flow.mayCopy) {
        GuideButton(stringResource(Res.string.vault_all_copy), isMain = flow.copy != Copy.DONE, flow::copy)
        when (flow.copy) {
            Copy.NONE -> Unit
            Copy.DONE -> Told(stringResource(Res.string.vault_all_copied))
            Copy.REFUSED -> Fault(stringResource(Res.string.vault_all_not_copied))
        }
        Help(stringResource(Res.string.vault_all_others))
    }
    Help(stringResource(Res.string.vault_all_away))
    Told(stringResource(Res.string.vault_new_loss))
    if (flow.isMaking) Busy() else GuideButton(stringResource(Res.string.vault_all_kept), isMain = !flow.mayCopy || flow.copy == Copy.DONE, flow::confirm)
}

/** Each with its number, from one side to the other, then down. */
@Composable
private fun AllWords(words: List<String>) {
    val style = text(17, CadranColors.Text, FontWeight.Bold)
    val lines = words.mapIndexed(::numbered)
    Box(Modifier.fillMaxWidth().border(1.dp, CadranColors.HairlineStrong, ROUND).padding(horizontal = 14.dp, vertical = 10.dp)) {
        // No service that is not made for whoever cannot see is given them.
        WordRows(lines, style, betweenRows = 8.dp) { BasicText(lines[it], Modifier.weight(1f).secret(), style = style) }
    }
}

internal fun numbered(index: Int, word: String) = "${index + 1}. $word"

/** As many [lines] in a row as fit, each drawn by [line] from its place: no word is cut, however large the texts, for they are held against the paper. [around] is what a line has beside its text. */
@Composable
internal fun WordRows(lines: List<String>, style: TextStyle, betweenRows: Dp, around: Dp = 0.dp, line: @Composable RowScope.(Int) -> Unit) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val widest = with(LocalDensity.current) { (lines.maxOfOrNull { measurer.measure(it, style, softWrap = false).size.width } ?: 0).toDp() } + around
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inARow = listOf(4, 2).firstOrNull { (widest + BETWEEN) * it - BETWEEN <= maxWidth } ?: 1
        Column(verticalArrangement = Arrangement.spacedBy(betweenRows)) {
            lines.indices.chunked(inARow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(BETWEEN)) { row.forEach { line(it) } }
            }
        }
    }
}

/** To go on is what stands out: words are lost otherwise. */
@Composable
internal fun Leaving(ask: StringResource, about: StringResource, onStay: () -> Unit, onLeave: () -> Unit) {
    BasicText(stringResource(ask), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
    Help(stringResource(about))
    Choices {
        GuideButton(stringResource(Res.string.vault_leave_stay), isMain = true, onStay)
        GuideButton(stringResource(Res.string.vault_leave_go), isMain = false, onLeave)
    }
}

/** Between two words of a row. */
private val BETWEEN = 8.dp
