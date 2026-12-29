package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.vault.wordsStartingWith
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.vault_check_again
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_check_help
import io.github.zimbrel.qorvel.resources.vault_check_wrong
import io.github.zimbrel.qorvel.resources.vault_leave_about
import io.github.zimbrel.qorvel.resources.vault_leave_ask
import io.github.zimbrel.qorvel.resources.vault_leave_go
import io.github.zimbrel.qorvel.resources.vault_leave_stay
import io.github.zimbrel.qorvel.resources.vault_new_about
import io.github.zimbrel.qorvel.resources.vault_new_backup
import io.github.zimbrel.qorvel.resources.vault_new_failed
import io.github.zimbrel.qorvel.resources.vault_new_loss
import io.github.zimbrel.qorvel.resources.vault_new_paper
import io.github.zimbrel.qorvel.resources.vault_new_show
import io.github.zimbrel.qorvel.resources.vault_new_storage
import io.github.zimbrel.qorvel.resources.vault_new_void
import io.github.zimbrel.qorvel.resources.vault_title
import io.github.zimbrel.qorvel.resources.vault_word_next
import io.github.zimbrel.qorvel.resources.vault_word_once
import io.github.zimbrel.qorvel.resources.vault_word_place
import io.github.zimbrel.qorvel.resources.vault_word_previous
import io.github.zimbrel.qorvel.resources.vault_word_written
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.settings.SettingsPage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The making of a vault, over the page of the vault until [onLeave]. The words follow one another in place; the rest is a page each. */
@Composable
internal fun NewVaultPage(flow: NewVaultFlow, onLeave: () -> Unit) {
    val back = { if (!flow.back()) onLeave() }
    BackStep(isOpen = true, back)
    key(flow.step::class) { SettingsPage(stringResource(Res.string.vault_title), onClose = back) { NewVaultSteps(flow, onLeave) } }
}

/** The step [flow] is at; [onClose] once nothing can be made. */
@Composable
private fun NewVaultSteps(flow: NewVaultFlow, onClose: () -> Unit) = Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(12.dp)) {
    when (val step = flow.step) {
        is NewVaultStep.Before -> Before(step.wereShown, flow::show)
        is NewVaultStep.Word -> Word(step.place, flow)
        is NewVaultStep.Check -> Check(step, flow)
        is NewVaultStep.Leaving -> Leaving(Res.string.vault_leave_ask, Res.string.vault_leave_about, flow::stay, flow::restart)
        NewVaultStep.Failed -> {
            Told(stringResource(Res.string.vault_new_failed))
            GuideButton(stringResource(Res.string.guide_close), isMain = true, onClose)
        }
        // The page says that there is one.
        NewVaultStep.Made -> Unit
    }
}

@Composable
private fun Before(wereShown: Boolean, onShow: () -> Unit) {
    if (wereShown) Fault(stringResource(Res.string.vault_new_void))
    Help("${stringResource(Res.string.vault_new_about)} ${stringResource(Res.string.vault_new_backup)}")
    Told(stringResource(Res.string.vault_new_loss))
    Help(stringResource(Res.string.vault_new_storage))
    Help(stringResource(Res.string.vault_new_paper))
    GuideButton(stringResource(Res.string.vault_new_show), isMain = true, onShow)
}

@Composable
private fun Word(place: Int, flow: NewVaultFlow) {
    BasicText(stringResource(Res.string.vault_word_place, place, flow.count), Modifier.said(), style = text(15, CadranColors.TextSecondary))
    // It is never said by itself, unlike what is around it.
    BasicText(flow.wordAt(place), Modifier.secret(), style = text(40, CadranColors.Text, FontWeight.ExtraBold))
    Help(stringResource(Res.string.vault_word_once))
    Choices {
        GuideButton(stringResource(if (place == flow.count) Res.string.vault_word_written else Res.string.vault_word_next), isMain = true, flow::next)
        if (place > 1) GuideButton(stringResource(Res.string.vault_word_previous), isMain = false) { flow.back() }
    }
}

@Composable
private fun Check(step: NewVaultStep.Check, flow: NewVaultFlow) {
    val found = remember(step.letters) { wordsStartingWith(step.letters) }
    TypedKeys(
        turn = listOf(step.asked, step.given.size), onErase = flow::erase, onEnter = { found.singleOrNull()?.let(flow::choose) },
        onCharacter = { character -> character.lowercaseChar().takeIf { it in 'a'..'z' }?.let(flow::type) },
    ) {
        BasicText(stringResource(Res.string.vault_check_ask, step.place), Modifier.said(), style = text(18, CadranColors.Text, FontWeight.Bold))
        if (step.wasWrong) Fault(stringResource(Res.string.vault_check_wrong)) else Help(stringResource(Res.string.vault_check_help))
        WordSoFar(step.letters, found, flow::type, flow::choose, flow::erase)
        GuideButton(stringResource(Res.string.vault_check_again), isMain = false, flow::showAgain)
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
