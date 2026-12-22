package io.github.zimbrel.qorvel.tv.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.NumberEntry
import io.github.zimbrel.qorvel.core.overlay.NumberedChannel
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * A channel number typed on a screen, one digit after the other: it is gone to [NUMBER_WAIT] after the last key, or at once by OK; Back
 * takes it away and does nothing else, any other key takes it away and does what it does. A number that leads nowhere is said for a while.
 */
@Stable
internal class NumberTyping(private val go: (Int) -> Boolean) {
    /** The number being typed, null when there is none. */
    var entry by mutableStateOf<NumberEntry?>(null)
        private set

    /** The last number that led nowhere, as long as it is said. */
    var refused by mutableStateOf<Int?>(null)
        private set

    // A key down holds the number back until its action comes: Back is only known once no second press follows.
    internal var presses by mutableIntStateOf(0)
        private set

    /** A key went down. */
    fun onPress() {
        presses++
    }

    /**
     * True when the key was for the number: a digit, OK and Back while one is typed. Any other key takes the number away. [heldOk] is what
     * a long OK does on the screen: it is not OK.
     */
    fun take(action: RemoteAction, keyCode: Int, heldOk: RemoteAction = RemoteAction.MENU): Boolean {
        refused = null
        val typed = entry
        if (action == RemoteAction.NUMBER_ENTRY) {
            // A key without a digit may have been given this action: it types nothing.
            val digit = RemoteKeys.DIGITS.indexOf(keyCode)
            if (digit >= 0) entry = (typed ?: NumberEntry.NONE).type(digit)
            return true
        }
        if (typed == null) return false
        entry = null
        return when {
            keyCode == RemoteKeys.DPAD_CENTER && action != heldOk -> true.also { goTo(typed) }
            else -> keyCode == RemoteKeys.BACK
        }
    }

    /** A key that is no action, an arrow of a list, takes the number away. */
    fun drop() {
        entry = null
        refused = null
    }

    internal fun goTo(typed: NumberEntry) {
        entry = null
        if (!go(typed.value)) refused = typed.value
    }

    internal fun forget() {
        refused = null
    }

    /** The digits typed and the channel they lead to, named by [nameOf], or the number that led nowhere; nothing the rest of the time. */
    @Composable
    fun Shown(nameOf: (NumberEntry) -> String?, modifier: Modifier = Modifier) {
        entry?.let { typed -> NumberEntryLabel(typed.digits, nameOf(typed), modifier) } ?: refused?.let { NumberRefusal(it, modifier) }
    }
}

/** A [NumberTyping] for as long as the screen is there; [go] goes to the channel of a number, false where none has it. */
@Composable
internal fun rememberNumberTyping(go: (Int) -> Boolean): NumberTyping {
    val currentGo by rememberUpdatedState(go)
    val typing = remember { NumberTyping { currentGo(it) } }
    // Read here rather than by the screen, which a key would compose again.
    LaunchedEffect(typing) {
        snapshotFlow { typing.entry?.let { it to typing.presses } }.collectLatest { typed ->
            if (typed == null) return@collectLatest
            delay(NUMBER_WAIT)
            typing.goTo(typed.first)
        }
    }
    LaunchedEffect(typing) {
        snapshotFlow { typing.refused }.collectLatest { refused ->
            if (refused == null) return@collectLatest
            delay(REFUSAL_SHOWN)
            typing.forget()
        }
    }
    return typing
}

/**
 * The name of the channel found by a number, that of its quality when it is one of a line, with the mark that tells it from those of the
 * same name: the qualities of a line, a line alone like another of its group.
 */
internal fun Map<Channel, EffectiveChannel>.nameOf(found: NumberedChannel): String? {
    val details = this[found.channel] ?: return null
    val quality = found.variant?.let { variant -> details.variants.firstOrNull { it.channel == variant } }
        ?: return details.mark?.let { "${details.name}$MARK_SEPARATOR$it" } ?: details.name
    return quality.quality?.takeUnless { quality.name.endsWith(it) }?.let { "${quality.name}$MARK_SEPARATOR$it" } ?: quality.name
}

private const val MARK_SEPARATOR = " · "

/** Where a number typed over a screen shows, from its top end: in the corner of the picture of [inset], as over the live, else in that of the screen. */
internal fun Modifier.numberPlace(inset: LiveInset?): Modifier =
    padding(top = (inset?.top ?: 0.dp) + NUMBER_MARGIN, end = (inset?.end ?: 0.dp) + NUMBER_MARGIN)

private val NUMBER_MARGIN = 12.dp

/** How long the remote is waited for after the last digit before the number is gone to. */
private val NUMBER_WAIT = 2.seconds

/** How long a number that leads nowhere is said. */
private val REFUSAL_SHOWN = 3.seconds
