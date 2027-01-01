package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.vault.WordsForPin
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_title
import io.github.zimbrel.qorvel.tv.vault.PinWordsFlow
import io.github.zimbrel.qorvel.tv.vault.refusalOf
import io.github.zimbrel.qorvel.ui.LocalSecretClipboard
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.SecretClipboard
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.Sheet
import io.github.zimbrel.qorvel.ui.live.SheetPanel
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.stringResource

/**
 * Asks for the 24 words of the vault in place of the forgotten PIN of [profileId], over the whole window, of which no picture is taken: [isOnScreen] has it so of the screen under it, where the system can be asked for that: not on a computer, [isOnAComputer]. They are
 * forgotten as this is left, and it is left with the app.
 */
@Composable
internal fun ForgottenPinWords(
    asked: suspend () -> WordsForPin, profileId: String, isOnScreen: MutableStateFlow<Boolean>, clipboard: SecretClipboard?, onRight: (WordsPass) -> Unit, onClose: () -> Unit,
    isOnAComputer: Boolean = false,
) {
    val right by rememberUpdatedState(onRight)
    val scope = rememberCoroutineScope()
    val flow = remember(profileId) { PinWordsFlow(scope, { asked().attempt(profileId, it) }, { asked().waitLeft() }) { right(it) } }
    DisposableEffect(flow) { onDispose(flow::close) }
    DisposableEffect(isOnScreen) {
        val before = isOnScreen.value
        isOnScreen.value = true
        onDispose { isOnScreen.value = before }
    }
    OnDeparture(onClose)
    CompositionLocalProvider(LocalSecretClipboard provides clipboard, LocalHidesWords provides isOnAComputer) {
        // Beside it, a touch would lose all that was typed.
        Sheet({ if (!flow.back()) onClose() }, isSecret = true, onBeside = {}) { ForgottenPinWordsPanel(flow, onClose, it) }
    }
}

@Composable
internal fun ForgottenPinWordsPanel(flow: PinWordsFlow, onClose: () -> Unit, modifier: Modifier = Modifier) = SheetPanel(stringResource(Res.string.pin_forgotten_words_title), modifier) {
    val refusal = refusalOf(flow)
    if (!flow.words.isComplete) {
        refusal?.let { Fault(it) }
        WordsTyping(flow.words, flow.work, flow::choose, flow::paste)
    } else if (flow.work.isBusy) {
        Busy()
    } else {
        WordsReview(flow.words, flow.work, flow::attempt, flow::paste, refusal)
    }
    GuideButton(stringResource(Res.string.ask_cancel), isMain = false, onClose)
}
