package io.github.zimbrel.qorvel.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.NumberEntry
import io.github.zimbrel.qorvel.core.overlay.NumberedChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_number_unknown
import io.github.zimbrel.qorvel.tv.live.nameOf
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiAppFont
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.stringResource

/**
 * The number of a channel typed on the keyboard, one digit after the other, as on the remote of a TV: it is gone to [NUMBER_WAIT] after the
 * last one, or at once by Enter; Escape takes it away and does nothing else, any other key takes it away and does what it does. One that
 * leads nowhere is said for a while. On the thread of the windows.
 */
@Stable
internal class NumberTyping {
    /** The number being typed, null when there is none. */
    var entry by mutableStateOf<NumberEntry?>(null)
        private set

    /** The one to go to, as soon as the channels are read. */
    var asked by mutableStateOf<NumberEntry?>(null)
        private set

    /** The last number that led nowhere, as long as it is said. */
    var refused by mutableStateOf<NumberEntry?>(null)
        private set

    /** Goes up at each digit, that of a number which has them all already included. */
    var presses by mutableIntStateOf(0)
        private set

    fun type(digit: Int) {
        refused = null
        asked = null
        entry = (entry ?: NumberEntry.NONE).type(digit)
        presses++
    }

    /** Another key than a digit: true when it was for the number, false when it is to do what it does. */
    fun take(key: Key): Boolean {
        val typed = entry
        drop()
        if (typed == null) return false
        if (key == Key.Enter || key == Key.NumPadEnter) asked = typed
        return key == Key.Enter || key == Key.NumPadEnter || key == Key.Escape
    }

    /** Takes the number away. */
    fun drop() {
        entry = null
        asked = null
        refused = null
    }

    fun ask() {
        asked = entry
        entry = null
    }

    /** What the number asked for came to. */
    fun answered(isFound: Boolean) {
        refused = asked.takeUnless { isFound }
        asked = null
    }
}

/** Where a number leads: among the [channels] there are, [find] tells which one it is, and [go] goes to it. */
internal class NumberedPlace(val channels: Flow<EffectiveList?>, val find: (EffectiveList, Int) -> NumberedChannel?, val go: (EffectiveList, NumberedChannel) -> Unit)

/** Goes to the number typed in [typing], and says it over the window with the name of its channel, or that it has none. The channels are read once a digit is typed. */
@Composable
internal fun NumberTyped(typing: NumberTyping, place: () -> NumberedPlace) {
    LaunchedEffect(typing.presses) {
        if (typing.entry == null) return@LaunchedEffect
        delay(NUMBER_WAIT)
        typing.ask()
    }
    val typed = typing.entry ?: typing.asked
    if (typed != null) {
        val leads = remember { place() }
        val list by produceState<EffectiveList?>(null, leads) { leads.channels.collect { value = it } }
        val found = list?.let { leads.find(it, typed.value) }
        NumberLabel(LocalUiAppColors.current.accent) {
            BasicText(typed.digits, style = said(28, CadranColors.Text), maxLines = 1, softWrap = false)
            list?.let { found?.let(it.channels::nameOf) }?.let { BasicText(it, style = said(13, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        LaunchedEffect(typing.asked, list == null) {
            val shown = list
            if (typing.asked == null || shown == null) return@LaunchedEffect
            typing.answered(found != null)
            found?.let { leads.go(shown, it) }
        }
    }
    val refused = typing.refused ?: return
    NumberLabel(CadranColors.OnAir) { BasicText(stringResource(Res.string.live_number_unknown, refused.value), style = said(13, CadranColors.Text)) }
    LaunchedEffect(refused) {
        delay(REFUSAL_SHOWN)
        typing.drop()
    }
}

/** At the top end of the window, under what says that the sound is off; read by a screen reader as it changes. */
@Composable
private fun NumberLabel(border: Color, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().padding(top = 56.dp, end = 12.dp), Alignment.TopEnd) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.widthIn(max = 360.dp).background(CadranColors.Night.copy(alpha = 0.92f), shape).border(1.dp, border, shape).padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.End,
    ) { content() }
}

@Composable
private fun said(size: Int, color: Color) = TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.Bold, fontFamily = LocalUiAppFont.current)

/**
 * The digit of a key, null for any other: the [character] it gives, or its place in the row of the digits, [rowCode] being that of X11, where
 * the keyboard has other signs there and asks for Shift, as in French.
 */
internal fun digitOf(character: Char, key: Key, isShifted: Boolean, rowCode: Int?): Int? = when {
    character in '0'..'9' -> character - '0'
    isShifted || character.isISOControl() || !character.isDefined() -> null
    key in DIGITS -> DIGITS.indexOf(key)
    rowCode in FIRST_DIGIT..FIRST_DIGIT + 9 -> (rowCode!! - FIRST_DIGIT + 1) % 10
    else -> null
}

private val DIGITS = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

/** What X11 numbers the key of 1; that of 0 comes after that of 9. */
private const val FIRST_DIGIT = 10

/** As long as on the TV. */
private val NUMBER_WAIT = 2.seconds
private val REFUSAL_SHOWN = 3.seconds
