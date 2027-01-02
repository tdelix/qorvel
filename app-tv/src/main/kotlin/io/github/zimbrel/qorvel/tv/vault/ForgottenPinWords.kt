package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.vault.WordsForPin
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_title
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.DialogLook
import kotlin.time.Duration
import org.jetbrains.compose.resources.stringResource

/** Asks for the 24 words of the vault in place of the forgotten PIN of [profileId], as [ForgottenPinWordsDialog] does. */
@Composable
internal fun ForgottenPinWords(asked: suspend () -> WordsForPin, profileId: String, onRight: (WordsPass) -> Unit, onClose: () -> Unit) =
    ForgottenPinWordsDialog({ asked().attempt(profileId, it) }, { asked().waitLeft() }, onRight, onClose)

/**
 * The 24 words over the screen, in a window that Android copies no picture of. Back undoes what was typed last, and closes this from the first word on. They are forgotten as this is left, and it is
 * left with the app.
 */
@Composable
internal fun ForgottenPinWordsDialog(attempt: suspend (typed: String) -> WordsForPinAttempt, waitLeft: suspend () -> Duration, onRight: (WordsPass) -> Unit, onClose: () -> Unit) {
    val right by rememberUpdatedState(onRight)
    val scope = rememberCoroutineScope()
    val flow = remember { PinWordsFlow(scope, attempt, waitLeft) { right(it) } }
    DisposableEffect(flow) { onDispose(flow::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onClose() }
    // Left is for the letters: from the first of them, it would lose the words.
    CadranDialog({ if (!flow.back()) onClose() }, closesOnLeft = false, look = DialogLook.WORDS, isSecret = true, onLongBack = onClose) {
        val refusal = refusalOf(flow)
        Text(stringResource(Res.string.pin_forgotten_words_title), style = MaterialTheme.typography.titleLarge)
        flow.work.said.forEach { said -> stringResource(said.text, said.with).let { if (said.isFault) Fault(it) else Text(it, Modifier.said()) } }
        if (!flow.words.isComplete) {
            refusal?.let { Fault(it) }
            WordToType(flow.words, flow::choose)
        } else if (flow.work.isBusy) {
            Text(stringResource(Res.string.vault_backup_busy), Modifier.said().focusedFirst().focusable())
        } else {
            WordsToCorrect(flow.words, flow.isCorrected, refusal, flow::attempt)
        }
    }
}
