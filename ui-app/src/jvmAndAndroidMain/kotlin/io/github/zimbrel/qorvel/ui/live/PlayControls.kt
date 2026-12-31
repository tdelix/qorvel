package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_next_channel
import io.github.zimbrel.qorvel.resources.live_pause_action
import io.github.zimbrel.qorvel.resources.live_play_action
import io.github.zimbrel.qorvel.resources.live_previous_channel
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import org.jetbrains.compose.resources.stringResource

/** The way from the channel that [session] plays to the next one of its group, or to the previous one; null where it is alone. [playsNow] tells that the viewer asks for a channel. */
@Composable
fun liveZap(session: LiveSession<*>, playsNow: () -> Unit): ((forward: Boolean) -> Unit)? {
    val around by session.around.collectAsState()
    return { forward: Boolean -> playsNow(); session.zap(forward) }.takeIf { around.size > 1 }
}

/** The pause between the ways to the neighbours, each the size of a finger; larger over the [middle] of a picture, on a shade that tells them from it. */
@Composable
internal fun PlayControls(session: LiveSession<*>, paused: Boolean, onZap: ((forward: Boolean) -> Unit)?, middle: Boolean = false) =
    Row(Modifier.semantics { isTraversalGroup = true }, Arrangement.spacedBy(if (middle) 32.dp else 0.dp), Alignment.CenterVertically) {
        val control: @Composable (Sign, String, () -> Unit) -> Unit = { sign, label, onClick -> if (middle) MiddleControl(sign, label, onClick) else Control(sign, label, onClick) }
        onZap?.let { zap -> control(Sign.PREVIOUS_CHANNEL, stringResource(Res.string.live_previous_channel)) { zap(false) } }
        control(if (paused) Sign.PLAY else Sign.PAUSE, stringResource(if (paused) Res.string.live_play_action else Res.string.live_pause_action)) { session.togglePause() }
        onZap?.let { zap -> control(Sign.NEXT_CHANNEL, stringResource(Res.string.live_next_channel)) { zap(true) } }
    }

@Composable
private fun MiddleControl(sign: Sign, label: String, onClick: () -> Unit) = Box(
    Modifier.size(64.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
) { SignImage(sign, CadranColors.Text, 30.sp) }

/** Whether the middle of the picture is free for [PlayControls]: a message with buttons has it otherwise. */
internal val LivePlayback.leavesTheMiddle: Boolean get() = this !is LivePlayback.Blocked && this !is LivePlayback.Failed

/** [middle] at the middle of the picture, or just above [bottom] where that one goes as high; the first [fade] of [bottom] is nothing but its shade. */
@Composable
internal fun MiddleAndBottom(modifier: Modifier, fade: Dp, middle: @Composable () -> Unit, bottom: @Composable () -> Unit) =
    Layout(listOf(middle, bottom), modifier) { (middles, bottoms), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val below = bottoms.map { it.measure(loose) }
        val over = middles.map { it.measure(loose) }
        val top = constraints.maxHeight - (below.maxOfOrNull { it.height } ?: 0)
        layout(constraints.maxWidth, constraints.maxHeight) {
            below.forEach { it.place((constraints.maxWidth - it.width) / 2, constraints.maxHeight - it.height) }
            over.forEach { it.place((constraints.maxWidth - it.width) / 2, minOf((constraints.maxHeight - it.height) / 2, top + (fade - 8.dp).roundToPx() - it.height).coerceAtLeast(0)) }
        }
    }
