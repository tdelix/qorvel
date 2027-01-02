package io.github.zimbrel.qorvel.desktop

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.Shortcut
import io.github.zimbrel.qorvel.ui.keys.arrow
import io.github.zimbrel.qorvel.ui.keys.shortcutOf
import io.github.zimbrel.qorvel.ui.live.MainEntry
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What the screens do of the keys that the thing under the focus left; set by them, as they are the ones to know where the viewer is. */
internal class KeyActions {
    var place: () -> MainEntry = { MainEntry.TV }
    var on: (Shortcut) -> Unit = {}

    /** The first arrow, while the focus is on nothing: false where the screen has no place of its own for it. */
    var enter: () -> Boolean = { false }

    /**
     * Does what a key does of the replay that plays: false where it does nothing of it. It [isFree] when it is not at work on the things of the
     * window, which an arrow goes through; [isHeld][held] when it repeats by itself.
     */
    var replay: (key: Key, held: Boolean, isFree: Boolean) -> Boolean = { _, _, _ -> false }

    /** The number being typed. */
    val numbers = NumberTyping()

    /** Whether a digit is that of the number of a channel, where the viewer is. */
    var takesNumbers: () -> Boolean = { false }
}

/**
 * [content], where the keys go: to what has the focus first, then to the shortcuts, then to the next thing the arrow points at. What is over the
 * window, as a menu, has its own keys, and none of them comes here. Something always has the focus, this if nothing else: a key is never lost.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Keys(actions: KeyActions, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val focus = LocalFocusManager.current
    val aim = remember { KeyAim() }
    val window = remember { FocusRequester() }
    val typing = remember { Typing() }
    val repeats = remember { Repeats() }
    var hasFocus by remember { mutableStateOf(false) }
    var isAlone by remember { mutableStateOf(false) }
    LaunchedEffect(hasFocus) { if (!hasFocus) window.requestFocus() }

    fun isForNumber(event: KeyEvent): Boolean {
        val digit = event.digit()?.takeUnless { typing.isOn || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed || !actions.takesNumbers() }
        if (digit == null) return event.key !in MODIFIERS && actions.numbers.take(event.key)
        if (!repeats.isOne(event.key)) actions.numbers.type(digit)
        return true
    }

    fun heard(event: KeyEvent): Boolean {
        val shortcut = shortcutOf(event.utf16CodePoint.toChar(), event.key == Key.Escape, event.isCtrlPressed || event.isAltPressed || event.isMetaPressed, actions.place(), typing.isOn)
        if (shortcut != null) {
            if (!repeats.isOne(event.key)) actions.on(shortcut)
            return true
        }
        val to = event.arrow?.takeUnless { typing.isOn } ?: return false
        aim.isOn = true
        return (isAlone && actions.enter()) || focus.moveFocus(to)
    }

    CompositionLocalProvider(LocalKeyAim provides aim) {
        InterceptPlatformTextInput(typing) {
            Box(
                modifier.fillMaxSize().pointerInput(aim) {
                    awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) { aim.isOn = false; actions.numbers.drop() } }
                }.onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyUp) repeats.end()
                    val isDown = event.type == KeyEventType.KeyDown
                    if (isDown && isForNumber(event)) return@onPreviewKeyEvent true
                    val hasCommand = event.isCtrlPressed || event.isAltPressed || event.isMetaPressed || event.isShiftPressed
                    // Before the thing under the focus, where a click left it: the arrows are not at work yet.
                    if (isDown && event.key in OF_A_REPLAY && !typing.isOn && !hasCommand) {
                        val isFree = event.key !in SIDES || !aim.isOn || isAlone
                        if (actions.replay(event.key, repeats.isOne(event.key), isFree)) return@onPreviewKeyEvent true
                    }
                    if (isDown && (event.key == Key.Tab || (!typing.isOn && event.arrow != null))) aim.isOn = true
                    // Before the list, which would go down a page under it.
                    val toChannel = event.toChannel(actions.place())?.takeUnless { typing.isOn || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed }
                    if (toChannel != null) {
                        if (isDown && !repeats.isOne(event.key)) actions.on(toChannel)
                        return@onPreviewKeyEvent true
                    }
                    // What was clicked last has the focus, but is not what the space bar is for: it pauses.
                    if (event.key != Key.Spacebar || typing.isOn || aim.isOn) return@onPreviewKeyEvent false
                    if (isDown) heard(event)
                    true
                }.onKeyEvent { it.type == KeyEventType.KeyDown && heard(it) }
                    .focusRequester(window).onFocusChanged { hasFocus = it.hasFocus; isAlone = it.isFocused }.focusable(),
                content = content,
            )
        }
    }
}

/** The channel a key goes to: those of the pages on the TV alone, for they go through the guide and the other pages, those of the tracks anywhere. */
private fun KeyEvent.toChannel(place: MainEntry): Shortcut? = when {
    key == Key.PageDown && place == MainEntry.TV -> Shortcut.NEXT
    key == Key.PageUp && place == MainEntry.TV -> Shortcut.PREVIOUS
    else -> awtEventOrNull?.let(::trackKey)
}

/** The digit it types, null for any other key. */
private fun KeyEvent.digit(): Int? = digitOf(utf16CodePoint.toChar(), key, isShiftPressed, awtEventOrNull?.takeIf { IS_X11 }?.let(::rawCode))

/** The arrows that go back and forward in a replay. */
private val SIDES = setOf(Key.DirectionLeft, Key.DirectionRight)

/** What a replay makes something of, the space bar apart, which pauses whatever plays. */
private val OF_A_REPLAY = SIDES + setOf(Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause, Key.MediaRewind, Key.MediaFastForward)

/** Those that go with another key: they leave the number that is typed. */
private val MODIFIERS = setOf(Key.ShiftLeft, Key.ShiftRight, Key.CtrlLeft, Key.CtrlRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight, Key.CapsLock, Key.NumLock)

/**
 * What the key of the next track or of the previous one asks for, null for another key. Java has no name for them, and tells only what
 * X11 numbers them, in the text of the event alone. The desktop may keep them for itself: none comes here then.
 */
internal fun trackKey(event: java.awt.event.KeyEvent): Shortcut? {
    if (event.keyCode != java.awt.event.KeyEvent.VK_UNDEFINED) return null
    return when (rawCode(event)) {
        NEXT_TRACK -> Shortcut.NEXT
        PREVIOUS_TRACK -> Shortcut.PREVIOUS
        else -> null
    }
}

private fun rawCode(event: java.awt.event.KeyEvent): Int? = RAW_CODE.find(event.paramString())?.groupValues?.get(1)?.toIntOrNull()

private val IS_X11 = System.getProperty("os.name") == "Linux"
private val RAW_CODE = Regex("rawCode=(\\d+)")
private const val NEXT_TRACK = 171
private const val PREVIOUS_TRACK = 173

/** A key held repeats itself, and does what it does once. Its release may be lost, as the window changes: a while later, it is pressed anew. */
private class Repeats {
    private var last: Key? = null
    private var at = TimeSource.Monotonic.markNow()

    fun isOne(key: Key): Boolean = (key == last && at.elapsedNow() < 1.seconds).also {
        last = key
        at = TimeSource.Monotonic.markNow()
    }

    fun end() {
        last = null
    }
}

/** Whether a field takes what is typed. */
@OptIn(ExperimentalComposeUiApi::class)
private class Typing : PlatformTextInputInterceptor {
    private var fields = 0
    val isOn: Boolean get() = fields > 0

    override suspend fun interceptStartInputMethod(request: PlatformTextInputMethodRequest, nextHandler: PlatformTextInputSession): Nothing {
        fields++
        try {
            nextHandler.startInputMethod(request)
        } finally {
            fields--
        }
    }
}
