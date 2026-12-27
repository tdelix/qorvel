package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.inputText
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.tv.device.inFront
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration.Companion.milliseconds

/**
 * One line of text under its [label]. The on-screen keyboard waits for OK, or for the Enter that some remotes send for it: opened by the
 * focus alone, it would take the arrows of whoever only passes by.
 *
 * @param onUp where Up leads, false when it leads nowhere; likewise for [onDown].
 * @param onAction the action key of the keyboard.
 * @param isSecret dots from the start, one for each character: for what is never read back.
 * @param hidesOnceLeft readable while it has the focus, dots once left: it holds a secret.
 */
@Composable
internal fun RemoteTextField(
    state: TextFieldState,
    label: String,
    onUp: () -> Boolean,
    onDown: () -> Boolean,
    onAction: () -> Unit,
    keyboard: KeyboardOptions,
    modifier: Modifier = Modifier,
    hidesOnceLeft: Boolean = false,
    isSecret: Boolean = false,
    inputTransformation: InputTransformation? = null,
) {
    val onScreen = LocalSoftwareKeyboardController.current
    val stepBack = LocalStepBack.current
    // What is typed runs left to right all the same: only an empty field surely has nothing on that side.
    val isRightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    var focused by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    // What the field held as the remote came, or as the on-screen keyboard closed: with another text, it was typed in with real keys since.
    var found: CharSequence by remember { mutableStateOf("") }
    val view = LocalView.current
    val showsKeyboard = LocalShowsKeyboard.current
    var wasShown by remember { mutableStateOf(false) }
    // Closed, the keyboard is to be opened again, and what was typed with it is not to be sent.
    fun onClosed() {
        typing = false
        found = state.text
    }
    fun follow() {
        val isShown = showsKeyboard(view)
        if (typing && wasShown && !isShown) onClosed()
        wasShown = isShown
    }
    // No key may go through the app while it is there: a text may come from a phone, and from Android 16 the system has the Back that closes it.
    // Not behind another app: one that does not say it shows is never seen to close.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(typing, lifecycle) {
        if (typing) lifecycle.inFront().collectLatest { isInFront ->
            while (isInFront && typing) {
                follow()
                delay(KEYBOARD_LOOKED_AT_EVERY)
            }
        }
    }
    // Asked for in so many words: found closed by the very key that opens it again, nothing the field is told changes.
    fun openKeyboard() {
        typing = true
        onScreen?.show()
    }
    // The Enter that is the action, while it is down: it acts as it is let go, or its release would press what the action gives the focus to.
    var enter by remember { mutableStateOf<Key?>(null) }
    val hidden = isSecret || !focused && hidesOnceLeft
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        BasicTextField(
            state = state,
            modifier = modifier
                .fillMaxWidth()
                .semantics {
                    // Beside the text, not in its place: a voice would read the label for what is typed.
                    stateDescription = label
                    // Compose hands the text under the dots to the autofill service, which may keep it.
                    contentDataType = ContentDataType.None
                    if (hidden) {
                        password()
                        // It would hold what the dots stand for.
                        inputText = AnnotatedString("")
                    }
                }
                .onFocusChanged {
                    if (it.isFocused && !focused) found = state.text
                    focused = it.isFocused
                    if (!it.isFocused) {
                        typing = false
                        enter = null
                    }
                }
                // The Back that closes the keyboard is seen here only: it never comes to the field.
                .onInterceptKeyBeforeSoftKeyboard { event ->
                    follow()
                    if (typing && event.key == Key.Back && event.type == KeyEventType.KeyUp) onClosed()
                    false
                }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyUp && event.key == enter) {
                        enter = null
                        if (!event.nativeKeyEvent.isCanceled) onAction()
                        return@onPreviewKeyEvent true
                    }
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> onDown()
                        Key.DirectionUp -> onUp()
                        Key.DirectionCenter, Key.ButtonA -> true.also { openKeyboard() }
                        // The action of the keyboard once something was typed or it was opened, from the next press on. An empty field has nothing
                        // to send: the app may have emptied it, as a PIN found wrong.
                        Key.Enter, Key.NumPadEnter -> when {
                            event.nativeKeyEvent.repeatCount > 0 -> true
                            typing || state.text.isNotEmpty() && !state.text.contentEquals(found) -> true.also { enter = event.key }
                            else -> true.also { openKeyboard() }
                        }
                        // The field would keep it, with nowhere to go; the buttons under it start further out, and are not beside it.
                        Key.DirectionLeft, Key.DirectionRight ->
                            (state.text.isEmpty() || !isRightToLeft && state.selection == TextRange.Zero) && stepBack?.onKey(event, isAtTheStart = true) == true
                        else -> false
                    }
                }
                .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.border, MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            inputTransformation = inputTransformation,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            keyboardOptions = keyboard.copy(showKeyboardOnFocus = typing),
            onKeyboardAction = { onAction() },
            outputTransformation = if (isSecret) DOTS else if (hidden) HIDDEN else null,
        )
    }
}

private val DOTS = OutputTransformation { if (length > 0) replace(0, length, "•".repeat(length)) }

/** Shorter than what it takes to go from the key that closes it to another one. */
private val KEYBOARD_LOOKED_AT_EVERY = 100.milliseconds

/** As many dots whatever the text, whose length is not shown either. */
private val HIDDEN = OutputTransformation { if (length > 0) replace(0, length, "••••••••") }
