package io.github.zimbrel.qorvel.ui.profiles

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.then
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.ask_save
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.pin_again
import io.github.zimbrel.qorvel.resources.pin_ask
import io.github.zimbrel.qorvel.resources.pin_ask_of
import io.github.zimbrel.qorvel.resources.pin_different
import io.github.zimbrel.qorvel.resources.pin_failed
import io.github.zimbrel.qorvel.resources.pin_forgotten
import io.github.zimbrel.qorvel.resources.pin_forgotten_new
import io.github.zimbrel.qorvel.resources.pin_forgotten_not_saved
import io.github.zimbrel.qorvel.resources.pin_forgotten_title
import io.github.zimbrel.qorvel.resources.pin_forgotten_to
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_use
import io.github.zimbrel.qorvel.resources.pin_help
import io.github.zimbrel.qorvel.resources.pin_label
import io.github.zimbrel.qorvel.resources.pin_length
import io.github.zimbrel.qorvel.resources.pin_new_of
import io.github.zimbrel.qorvel.resources.pin_ok
import io.github.zimbrel.qorvel.resources.pin_wait
import io.github.zimbrel.qorvel.resources.pin_wrong
import io.github.zimbrel.qorvel.resources.profiles_pin_saved
import io.github.zimbrel.qorvel.tv.profiles.ForgottenPin
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.profiles.PinWay
import io.github.zimbrel.qorvel.tv.profiles.PinWords
import io.github.zimbrel.qorvel.tv.profiles.WordsStep
import io.github.zimbrel.qorvel.tv.profiles.saidOfForgotten
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.Sheet
import io.github.zimbrel.qorvel.ui.live.SheetPanel
import io.github.zimbrel.qorvel.ui.live.text
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** What became of the last try. */
private enum class Refused { WRONG, FAILED }

/**
 * Asks for the PIN of [source] over the whole window, [whose] being the profile when it is not the one in use; [title] says it in its own words. It closes as the app is left:
 * whoever comes back may be the child, and a PIN that was being looked at opens nothing.
 */
@Composable
internal fun PinSheet(source: PinSource, onRight: (PinPass) -> Unit, onCancel: () -> Unit, whose: String? = null, title: String? = null) {
    OnDeparture(onCancel)
    val departures = LocalDepartures.current
    // The answer may come as the app is left, before anything hears of it.
    val asked = remember { departures.value }
    val opens = { pass: PinPass -> if (departures.value == asked) onRight(pass) }
    var isForgotten by remember { mutableStateOf(false) }
    val forgotten = source.forgotten
    if (isForgotten && forgotten != null) return ForgottenPinSheet(forgotten, whose, onClose = { isForgotten = false })
    Sheet(onCancel) { PinPanel(source, opens, onCancel, whose, onForgotten = { isForgotten = true }.takeIf { forgotten != null }, it, title) }
}

@Composable
internal fun PinPanel(source: PinSource, onRight: (PinPass) -> Unit, onCancel: () -> Unit, whose: String?, onForgotten: (() -> Unit)?, modifier: Modifier = Modifier, title: String? = null) {
    val typed = remember { TextFieldState() }
    var refused by remember { mutableStateOf<Refused?>(null) }
    var wait by remember { mutableStateOf(Duration.ZERO) }
    var isTrying by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(source) { wait = source.waitLeft() }
    LaunchedEffect(wait > Duration.ZERO) {
        while (wait > Duration.ZERO) {
            // Until what shows changes. The device tells the rest, which may have slept meanwhile.
            delay((wait.inWholeMilliseconds % 1.minutes.inWholeMilliseconds).milliseconds.takeIf { it > Duration.ZERO } ?: 1.minutes)
            wait = source.waitLeft()
        }
    }
    val attempt: () -> Unit = {
        val pin = Pin.of(typed.text.toString())
        when {
            isTrying -> Unit
            // No PIN is that short: it is told without costing a try.
            pin == null -> {
                refused = Refused.WRONG
                typed.clearText()
            }
            else -> {
                isTrying = true
                scope.launch {
                    when (val end = source.attempt(pin)) {
                        is PinAttempt.Right -> onRight(end.pass)
                        is PinAttempt.Wrong -> {
                            refused = Refused.WRONG
                            wait = end.wait
                        }
                        is PinAttempt.Waiting -> wait = end.left
                        PinAttempt.NotSet, null -> refused = Refused.FAILED
                    }
                    typed.clearText()
                    isTrying = false
                }
            }
        }
    }
    val message = when {
        // Rounded up, for it to be told again each minute and no more.
        wait > Duration.ZERO -> stringResource(Res.string.pin_wait, (wait + 1.minutes - 1.milliseconds).inWholeMinutes.toInt())
        typed.text.isNotEmpty() -> null
        refused == Refused.WRONG -> stringResource(Res.string.pin_wrong)
        refused == Refused.FAILED -> stringResource(Res.string.pin_failed)
        else -> null
    }
    PinForm(
        title ?: whose?.let { stringResource(Res.string.pin_ask_of, it) } ?: stringResource(Res.string.pin_ask), listOf(typed to stringResource(Res.string.pin_label)), message,
        stringResource(Res.string.pin_ok), attempt, onCancel, modifier, onForgotten = onForgotten,
    )
}

/** What to do about a forgotten PIN, that of [whose] when it is not the profile in use: who gives a new one, the adult's profile to go to first, or the words of the vault. */
@Composable
private fun ForgottenPinSheet(forgotten: ForgottenPin, whose: String?, onClose: () -> Unit) {
    val ways by produceState<Pair<PinWay?, PinWords?>?>(null) { value = forgotten.way() to forgotten.words() }
    var chosen by remember { mutableStateOf<ViewerProfile?>(null) }
    var step by remember { mutableStateOf<WordsStep?>(null) }
    var hasFailed by remember { mutableStateOf(false) }
    val (found, words) = ways ?: return
    val to = chosen
    if (to != null && found is PinWay.Leaving) return PinSheet(
        remember(to) { found.pin(to.id) }, onRight = { if (chosen === to) forgotten.onLeave(to.id, it) }, onCancel = { chosen = null }, whose = profileDisplayName(to.name),
    )
    val leaveTheWords = { step = null }
    when (val at = step) {
        null -> Sheet(onClose) { ForgottenPinPanel(found, { chosen = it }, onClose, it, words, onWords = { hasFailed = false; step = WordsStep.Words }, hasFailed) }
        WordsStep.Words -> if (words is PinWords.Asked) words.screen({ step = WordsStep.NewPin(it) }, leaveTheWords)
        is WordsStep.NewPin -> if (words is PinWords.Asked) NewPinByTheWords(at, words, whose, onEnd = { isSaved -> hasFailed = !isSaved; step = if (isSaved) WordsStep.Saved else null }, leaveTheWords)
        WordsStep.Saved -> Sheet(onClose) { PinSavedPanel(onClose, it) }
    }
}

/** The PIN that the words give, once: whatever becomes of it, they are to be typed again for another one. */
@Composable
private fun NewPinByTheWords(step: WordsStep.NewPin, words: PinWords.Asked, whose: String?, onEnd: (isSaved: Boolean) -> Unit, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    var isSaving by remember { mutableStateOf(false) }
    Sheet(onCancel) { modifier ->
        NewPinPanel(
            whose?.let { stringResource(Res.string.pin_new_of, it) } ?: stringResource(Res.string.pin_forgotten_new),
            onSave = { pin ->
                if (!isSaving) {
                    isSaving = true
                    scope.launch { onEnd(words.setPin(pin, step.pass)) }
                }
            },
            onCancel, modifier,
        )
    }
}

/** It is to be given then: the words open nothing. */
@Composable
internal fun PinSavedPanel(onClose: () -> Unit, modifier: Modifier = Modifier) = SheetPanel(stringResource(Res.string.pin_forgotten_title), modifier) {
    BasicText(stringResource(Res.string.profiles_pin_saved), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = text(15, CadranColors.Text))
    GuideButton(stringResource(Res.string.guide_close), isMain = true, onClose)
}

/** [way] is null when the profiles could not be read, and [words] when the vault could not. [hasFailed]: the PIN that the words gave could not be written. */
@Composable
internal fun ForgottenPinPanel(
    way: PinWay?, onChoose: (ViewerProfile) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier, words: PinWords? = PinWords.NoVault, onWords: () -> Unit = {}, hasFailed: Boolean = false,
) = SheetPanel(stringResource(Res.string.pin_forgotten_title), modifier) {
    if (hasFailed) BasicText(stringResource(Res.string.pin_forgotten_not_saved), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = text(14, ERROR))
    saidOfForgotten(way, words).forEach { BasicText(stringResource(it), style = text(15, CadranColors.TextSecondary)) }
    (way as? PinWay.Leaving)?.profiles?.forEach { profile ->
        GuideButton(stringResource(Res.string.pin_forgotten_to, profileDisplayName(profile.name)), isMain = true) { onChoose(profile) }
    }
    if (words is PinWords.Asked) GuideButton(stringResource(Res.string.pin_forgotten_words_use), isMain = way !is PinWay.Leaving, onWords)
    GuideButton(stringResource(Res.string.guide_close), isMain = false, onClose)
}

/** Asks twice for a new PIN, for a slip not to lock its profile for good; [title] says whose. */
@Composable
internal fun NewPinPanel(title: String, onSave: (Pin) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val (once, again) = remember { TextFieldState() to TextFieldState() }
    // What was refused, told until it changes.
    var refused by remember { mutableStateOf<Pair<String, String>?>(null) }
    val typed = once.text.toString() to again.text.toString()
    val pin = Pin.of(typed.first)
    val message = if (refused != typed) null else if (pin == null) stringResource(Res.string.pin_length) else stringResource(Res.string.pin_different)
    PinForm(
        title, listOf(once to stringResource(Res.string.pin_label), again to stringResource(Res.string.pin_again)), message, stringResource(Res.string.ask_save),
        onAction = { if (pin != null && typed.first == typed.second) onSave(pin) else refused = typed },
        onCancel, modifier, help = stringResource(Res.string.pin_help),
    )
}

@Composable
private fun PinForm(
    title: String, fields: List<Pair<TextFieldState, String>>, message: String?, action: String, onAction: () -> Unit, onCancel: () -> Unit, modifier: Modifier,
    help: String? = null, onForgotten: (() -> Unit)? = null,
) = SheetPanel(title, modifier) {
    val places = remember { fields.map { FocusRequester() } }
    val shape = RoundedCornerShape(10.dp)
    val accent = LocalUiAppColors.current.accent
    fields.forEachIndexed { index, (state, label) ->
        val isLast = index == fields.lastIndex
        BasicText(label, style = text(13, CadranColors.TextSecondary))
        BasicSecureTextField(
            state,
            Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRequester(places[index]).background(LocalUiAppColors.current.background, shape).border(1.dp, accent, shape)
                .padding(12.dp).semantics { contentDescription = label },
            inputTransformation = DIGITS,
            textStyle = text(18, CadranColors.Text),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.NumberPassword, imeAction = if (isLast) ImeAction.Done else ImeAction.Next),
            onKeyboardAction = { if (isLast) onAction() else places[index + 1].requestFocus() },
            cursorBrush = SolidColor(accent),
            textObfuscationMode = TextObfuscationMode.Hidden,
        )
    }
    message?.let { BasicText(it, style = text(14, ERROR), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GuideButton(action, isMain = true, onAction)
        GuideButton(stringResource(Res.string.ask_cancel), isMain = false, onCancel)
        onForgotten?.let { GuideButton(stringResource(Res.string.pin_forgotten), isMain = false, it) }
    }
    help?.let { BasicText(it, style = text(13, CadranColors.TextSecondary)) }
    LaunchedEffect(Unit) { places.first().requestFocus() }
}

private val DIGITS = InputTransformation.maxLength(Pin.LENGTH.last).then { if (asCharSequence().any { it !in '0'..'9' }) revertAllChanges() }
internal val ERROR = Color(0xFFF0686C)
