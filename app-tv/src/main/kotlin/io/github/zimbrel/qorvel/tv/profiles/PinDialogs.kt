package io.github.zimbrel.qorvel.tv.profiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.then
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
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
import io.github.zimbrel.qorvel.resources.pin_forgotten_erase
import io.github.zimbrel.qorvel.resources.pin_forgotten_here
import io.github.zimbrel.qorvel.resources.pin_forgotten_leave
import io.github.zimbrel.qorvel.resources.pin_forgotten_other
import io.github.zimbrel.qorvel.resources.pin_forgotten_title
import io.github.zimbrel.qorvel.resources.pin_forgotten_to
import io.github.zimbrel.qorvel.resources.pin_help
import io.github.zimbrel.qorvel.resources.pin_label
import io.github.zimbrel.qorvel.resources.pin_length
import io.github.zimbrel.qorvel.resources.pin_ok
import io.github.zimbrel.qorvel.resources.pin_wait
import io.github.zimbrel.qorvel.resources.pin_wrong
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.RemoteTextField
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** How the PIN of a profile is tried. */
class PinSource(
    /** Null when it could not be looked at. */
    val attempt: suspend (Pin) -> PinAttempt?,
    /** How long none is taken, zero when one is. */
    val waitLeft: suspend () -> Duration,
    /** What to do once it is forgotten; null to say nothing of it. */
    val forgotten: ForgottenPin? = null,
)

/** The way past a PIN that nobody remembers. */
class ForgottenPin(
    /** As the profiles are when it is asked for; null when they could not be read. */
    val way: suspend () -> PinWay?,
    /** Leaves the child's profile in use for the adult's profile [PinWay.Leaving] told of, whose PIN was given. */
    val onLeave: (id: String, pass: PinPass) -> Unit,
)

/** Who gives a new PIN in place of a forgotten one. */
sealed interface PinWay {
    /** The profile in use, an adult's. */
    data object FromHere : PinWay

    /** Another adult's profile, to be used first. */
    data object FromAnother : PinWay

    /** One of [profiles], adults' ones: the child's profile in use is left for it with the PIN it has, [pin] asking for it. */
    class Leaving(val profiles: List<ViewerProfile>, val pin: (profileId: String) -> PinSource) : PinWay

    /** Nobody. */
    data object None : PinWay
}

/** The way past the forgotten PIN of [profileId], [current] being the one of [all] that is in use. */
internal fun wayPast(profileId: String, current: ViewerProfile, all: List<ViewerProfile>, pin: (profileId: String) -> PinSource): PinWay {
    val others = all.filter { it.id != profileId && !it.isChild }
    return when {
        current.isChild && others.any { it.isWayOut } -> PinWay.Leaving(others.filter { it.isWayOut }, pin)
        // Its own PIN leaves it for an adult's that has none, unless it is the one forgotten.
        current.isChild && current.id == profileId -> PinWay.None
        current.id != profileId && !current.isChild -> PinWay.FromHere
        others.isNotEmpty() -> PinWay.FromAnother
        else -> PinWay.None
    }
}

/** What became of the PIN that was typed, null before the first one. */
private sealed interface Refused {
    data object Wrong : Refused
    data object Failed : Refused
}

/**
 * Asks for the PIN of the profile in use, or of the one called [whose], over the screen. It is typed as dots, kept nowhere, and gone once looked at.
 *
 * @param onRight it was the right one.
 */
@Composable
internal fun PinDialog(source: PinSource, onRight: (PinPass) -> Unit, onCancel: () -> Unit, whose: String? = null) {
    var isForgotten by remember { mutableStateOf(false) }
    if (isForgotten && source.forgotten != null) {
        ForgottenPinDialog(source.forgotten, onClose = { isForgotten = false })
        return
    }
    val typed = remember { TextFieldState() }
    var refused by remember { mutableStateOf<Refused?>(null) }
    var wait by remember { mutableStateOf(Duration.ZERO) }
    var isTrying by remember { mutableStateOf(false) }
    var refusals by remember { mutableIntStateOf(0) }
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
                refused = Refused.Wrong
                typed.clearText()
                refusals++
            }
            else -> {
                isTrying = true
                scope.launch {
                    when (val end = source.attempt(pin)) {
                        is PinAttempt.Right -> onRight(end.pass)
                        is PinAttempt.Wrong -> {
                            refused = Refused.Wrong
                            wait = end.wait
                        }
                        is PinAttempt.Waiting -> wait = end.left
                        PinAttempt.NotSet, null -> refused = Refused.Failed
                    }
                    typed.clearText()
                    isTrying = false
                    refusals++
                }
            }
        }
    }
    // Between two waits, more than the last message holds.
    val message = when {
        // Rounded up, for it to be told again each minute and no more.
        wait > Duration.ZERO -> stringResource(Res.string.pin_wait, (wait + 1.minutes - 1.milliseconds).inWholeMinutes.toInt())
        typed.text.isNotEmpty() -> null
        refused == Refused.Wrong -> stringResource(Res.string.pin_wrong)
        refused == Refused.Failed -> stringResource(Res.string.pin_failed)
        else -> null
    }
    val title = whose?.let { stringResource(Res.string.pin_ask_of, it) } ?: stringResource(Res.string.pin_ask)
    PinForm(title, listOf(typed to stringResource(Res.string.pin_label)), message, stringResource(Res.string.pin_ok), attempt, onCancel, onForgotten = { isForgotten = true }.takeIf { source.forgotten != null }, startsOver = refusals)
}

/** What to do about a PIN that is forgotten; from a child's profile, the ones to leave it for. */
@Composable
private fun ForgottenPinDialog(forgotten: ForgottenPin, onClose: () -> Unit) {
    val way by produceState<Result<PinWay?>?>(null) { value = Result.success(forgotten.way()) }
    var chosen by remember { mutableStateOf<ViewerProfile?>(null) }
    // Whoever comes back to the app may be the child: a PIN that was being looked at opens nothing.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { chosen = null }
    val found = (way ?: return).getOrNull()
    val to = chosen
    if (to != null && found is PinWay.Leaving) {
        PinDialog(
            remember(to) { found.pin(to.id) },
            onRight = { if (chosen === to) forgotten.onLeave(to.id, it) },
            onCancel = { chosen = null },
            whose = profileDisplayName(to.name),
        )
        return
    }
    val message = stringResource(
        when (found) {
            PinWay.FromHere -> Res.string.pin_forgotten_here
            PinWay.FromAnother -> Res.string.pin_forgotten_other
            is PinWay.Leaving -> Res.string.pin_forgotten_leave
            PinWay.None -> Res.string.pin_forgotten_erase
            null -> Res.string.pin_failed
        },
    )
    CadranDialog(onClose, Modifier.asking(stringResource(Res.string.pin_forgotten_title), message)) {
        val focus = remember { FocusRequester() }
        Text(stringResource(Res.string.pin_forgotten_title), style = MaterialTheme.typography.titleLarge)
        Text(message)
        (found as? PinWay.Leaving)?.profiles?.forEach { profile ->
            Button({ chosen = profile }, colors = cadranButtonColors()) {
                Text(stringResource(Res.string.pin_forgotten_to, profileDisplayName(profile.name)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Button(onClose, Modifier.focusRequester(focus), colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_close)) }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

/** Asks twice for a new PIN, for a slip not to lock its profile for good; [title] says whose. */
@Composable
internal fun NewPinDialog(title: String, onSave: (Pin) -> Unit, onCancel: () -> Unit) {
    val (once, again) = remember { TextFieldState() to TextFieldState() }
    // What was refused, told until it changes.
    var refused by remember { mutableStateOf<Pair<String, String>?>(null) }
    val typed = once.text.toString() to again.text.toString()
    val pin = Pin.of(typed.first)
    val message = if (refused != typed) null else if (pin == null) stringResource(Res.string.pin_length) else stringResource(Res.string.pin_different)
    PinForm(
        title, listOf(once to stringResource(Res.string.pin_label), again to stringResource(Res.string.pin_again)), message,
        stringResource(Res.string.ask_save),
        onAction = { if (pin != null && typed.first == typed.second) onSave(pin) else refused = typed },
        onCancel,
        help = stringResource(Res.string.pin_help),
    )
}

/** @param startsOver the remote goes back to the first field each time it changes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PinForm(
    title: String,
    fields: List<Pair<TextFieldState, String>>,
    message: String?,
    action: String,
    onAction: () -> Unit,
    onCancel: () -> Unit,
    help: String? = null,
    onForgotten: (() -> Unit)? = null,
    startsOver: Int = 0,
) {
    val places = remember { fields.map { FocusRequester() } }
    val button = remember { FocusRequester() }
    var isOnButtons by remember { mutableStateOf(false) }
    var isOnAction by remember { mutableStateOf(false) }
    // At the top, for the on-screen keyboard not to cover it.
    CadranDialog(onCancel, Modifier.fillMaxSize().wrapContentSize(Alignment.TopCenter).padding(top = 48.dp, bottom = 12.dp).asking(title, help), margin = 0.dp) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        fields.forEachIndexed { index, (state, label) ->
            val isLast = index == fields.lastIndex
            RemoteTextField(
                state, label,
                onUp = { if (index > 0) places[index - 1].requestFocus() else true },
                onDown = { (if (isLast) button else places[index + 1]).requestFocus() },
                onAction = { if (isLast) onAction() else places[index + 1].requestFocus() },
                keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.NumberPassword, imeAction = if (isLast) ImeAction.Done else ImeAction.Next),
                modifier = Modifier.focusRequester(places[index]).testTag(PIN_FIELD_TAG),
                isSecret = true,
                inputTransformation = DIGITS,
            )
        }
        message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
        // Above the buttons, for the remote to scroll past it in large texts.
        help?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        FlowRow(Modifier.onFocusChanged { isOnButtons = it.hasFocus }, Arrangement.spacedBy(16.dp), Arrangement.spacedBy(8.dp)) {
            Button(onAction, Modifier.focusRequester(button).onFocusChanged { isOnAction = it.isFocused }, colors = cadranButtonColors()) { Text(action) }
            Button(onCancel, colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
            onForgotten?.let { Button(it, colors = cadranButtonColors()) { Text(stringResource(Res.string.pin_forgotten)) } }
        }
        // Not from what gives the PIN up, or asks what to do without it.
        LaunchedEffect(startsOver) { if (!isOnButtons || isOnAction) places.first().requestFocus() }
    }
}

private val DIGITS = InputTransformation.maxLength(Pin.LENGTH.last).then { if (asCharSequence().any { it !in '0'..'9' }) revertAllChanges() }

internal const val PIN_FIELD_TAG = "pin"
