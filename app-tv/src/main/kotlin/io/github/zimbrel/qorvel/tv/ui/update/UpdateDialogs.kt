package io.github.zimbrel.qorvel.tv.ui.update

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.update_notice
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.channels.BrandSign
import io.github.zimbrel.qorvel.tv.live.NOTICE_RADIUS
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.UpdateState
import io.github.zimbrel.qorvel.ui.update.UpdateMessage
import io.github.zimbrel.qorvel.ui.update.updateMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/**
 * The in-app update over the screens, drawn with them, hence after the first-launch preparation
 * (PreparationGate). The check starts after their first frame, so as not to
 * delay it, and again when the app comes back to the front.
 *
 * Nothing opens over a full-screen playback ([playing]): an offer that comes then waits for the return to a browsing screen, and is
 * told once by a short notice that takes no key. A message that is already on the screen, or that is there as the app opens or comes back
 * ([starting]), stays until it is answered, Back included, whatever the screen that opens: [onHeld] tells the app, which asks for no stream
 * meanwhile. Another window ([covered]) hides it without answering it.
 */
@Composable
fun UpdateDialogs(updates: UpdateFlow, playing: Boolean, covered: Boolean = false, starting: Boolean = false, onHeld: (Boolean) -> Unit = {}) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(updates, lifecycle) {
        lifecycle.inFront().collectLatest { inFront ->
            if (!inFront) return@collectLatest
            withFrameNanos { }
            updates.opened()
        }
    }
    val state by updates.state.collectAsState()
    var held by remember { mutableStateOf(false) }
    val isHeld = state != UpdateState.Idle && (held || starting || !playing)
    SideEffect { held = isHeld }
    LaunchedEffect(isHeld) { onHeld(isHeld) }
    val current = state
    var told by remember { mutableStateOf<UpdateOffer?>(null) }
    if (current is UpdateState.Offered && playing && !isHeld && !covered) UpdateNotice(current.offer, isTold = told == current.offer) { told = current.offer }
    if (covered || (playing && !isHeld)) return
    val formats = LocalFormats.current
    updateMessage(current, updates, formats::number)?.let { UpdateDialog(it) }
}

/** What tells, once for each offer and for a few seconds, that one waits for the list: no focus, no key. */
@Composable
private fun UpdateNotice(offer: UpdateOffer, isTold: Boolean, onTold: () -> Unit) {
    var shown by remember { mutableStateOf(!isTold) }
    LaunchedEffect(offer) {
        if (isTold) return@LaunchedEffect
        onTold()
        delay(NOTICE_SECONDS.seconds)
        shown = false
    }
    if (!shown) return
    Box(Modifier.fillMaxSize().padding(48.dp), contentAlignment = Alignment.TopEnd) {
        val shape = RoundedCornerShape(NOTICE_RADIUS)
        Text(
            stringResource(Res.string.update_notice),
            Modifier
                .widthIn(max = 560.dp)
                .background(CadranColors.Night.copy(alpha = 0.92f), shape)
                .border(1.dp, CadranColors.HairlineStrong, shape)
                .padding(horizontal = 14.dp, vertical = 7.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            color = CadranColors.Text,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

private const val NOTICE_SECONDS = 5

/** One step: a title, a message, and its buttons, the first one focused. */
@Composable
private fun UpdateDialog(said: UpdateMessage) {
    CadranDialog(said.onBack, Modifier.asking(said.title, said.message)) {
        // The app's sign tells this dialog from one of the system's.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            BrandSign(24.dp)
            Text(said.title, style = MaterialTheme.typography.titleLarge)
        }
        Text(said.message, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val first = remember { FocusRequester() }
            said.actions.forEachIndexed { index, action ->
                key(action.label) {
                    Button(
                        onClick = action.onClick,
                        modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                        colors = cadranButtonColors(),
                    ) { Text(action.label) }
                }
            }
            LaunchedEffect(said.actions.first().label) { first.requestFocus() }
        }
    }
}
