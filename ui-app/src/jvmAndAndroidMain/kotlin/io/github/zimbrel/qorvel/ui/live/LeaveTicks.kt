package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.selection_continue
import io.github.zimbrel.qorvel.resources.selection_items_ticked
import io.github.zimbrel.qorvel.resources.selection_leave
import io.github.zimbrel.qorvel.resources.selection_leave_title
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.settings.Question
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The way out of what is ticked, as on the TV: from two items on, giving them up is asked first, as one Back too many must not lose them. */
@Stable
internal class LeavingTicks {
    /** How many are ticked and shown, as the screen tells it. */
    var count = 0

    var isAsked by mutableStateOf(false)
        private set

    /** Where the viewer was going when asked; null when they only put the ticks away. */
    private var onward: (() -> Unit)? = null

    /** Gives them up by [end], then goes on to where [onward] leads. */
    fun leave(onward: (() -> Unit)? = null, end: () -> Unit) {
        if (count >= 2) {
            this.onward = onward
            isAsked = true
        } else {
            end()
            onward?.invoke()
        }
    }

    fun stay() {
        isAsked = false
        onward = null
    }

    fun confirm(end: () -> Unit) {
        val go = onward
        stay()
        end()
        go?.invoke()
    }
}

/** Tells [leaving] that [count] items are ticked, as long as they are being ticked, and asks what it is to; [onEnd] gives them up. */
@Composable
internal fun LeavingAsked(leaving: LeavingTicks, count: Int, onEnd: () -> Unit) {
    SideEffect { leaving.count = count }
    DisposableEffect(leaving) {
        onDispose {
            leaving.count = 0
            leaving.stay()
        }
    }
    if (leaving.isAsked) Question(
        stringResource(Res.string.selection_leave_title), pluralStringResource(Res.plurals.selection_items_ticked, count, LocalUiFormats.current.number(count)),
        stringResource(Res.string.selection_leave), cancel = stringResource(Res.string.selection_continue), onCancel = leaving::stay,
    ) { leaving.confirm(onEnd) }
}
