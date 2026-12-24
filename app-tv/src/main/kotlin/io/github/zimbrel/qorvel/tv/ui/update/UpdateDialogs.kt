package io.github.zimbrel.qorvel.tv.ui.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.update_cancel
import io.github.zimbrel.qorvel.resources.update_cancelled
import io.github.zimbrel.qorvel.resources.update_close
import io.github.zimbrel.qorvel.resources.update_downloading
import io.github.zimbrel.qorvel.resources.update_error_install
import io.github.zimbrel.qorvel.resources.update_failed_title
import io.github.zimbrel.qorvel.resources.update_install
import io.github.zimbrel.qorvel.resources.update_installing
import io.github.zimbrel.qorvel.resources.update_later
import io.github.zimbrel.qorvel.resources.update_notice
import io.github.zimbrel.qorvel.resources.update_offer_message
import io.github.zimbrel.qorvel.resources.update_offer_title
import io.github.zimbrel.qorvel.resources.update_permission_manual
import io.github.zimbrel.qorvel.resources.update_permission_message
import io.github.zimbrel.qorvel.resources.update_permission_open
import io.github.zimbrel.qorvel.resources.update_permission_title
import io.github.zimbrel.qorvel.resources.update_retry
import io.github.zimbrel.qorvel.resources.update_running_title
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.channels.BrandSign
import io.github.zimbrel.qorvel.tv.live.NOTICE_RADIUS
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.text.megabytes
import io.github.zimbrel.qorvel.tv.ui.text.refusalText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.update.DownloadRefusal
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.UpdateState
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
    when (current) {
        UpdateState.Idle -> Unit
        is UpdateState.Offered -> OfferDialog(current.offer, updates)
        is UpdateState.NeedsPermission -> PermissionDialog(current.settings, updates)
        is UpdateState.Downloading -> ProgressDialog(stringResource(Res.string.update_downloading, current.offer.versionName), updates)
        is UpdateState.Installing -> {
            ConfirmationLauncher(current.confirmation, updates)
            ProgressDialog(stringResource(Res.string.update_installing, current.offer.versionName), updates)
        }
        is UpdateState.Refused -> FailureDialog(
            stringResource(refusalText(current.reason)),
            updates,
            canRetry = current.reason == DownloadRefusal.NETWORK || current.reason == DownloadRefusal.NO_SPACE,
        )
        is UpdateState.NotInstalled -> FailureDialog(
            stringResource(if (current.cancelled) Res.string.update_cancelled else Res.string.update_error_install),
            updates,
            canRetry = false,
        )
    }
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

@Composable
private fun OfferDialog(offer: UpdateOffer, updates: UpdateFlow) = UpdateDialog(
    title = stringResource(Res.string.update_offer_title),
    message = stringResource(Res.string.update_offer_message, offer.versionName, LocalFormats.current.number(megabytes(offer.size))),
    actions = listOf(
        DialogAction(stringResource(Res.string.update_install), updates::install),
        DialogAction(stringResource(Res.string.update_later), updates::dismiss),
    ),
    onBack = updates::dismiss,
)

/** Without a [settings] screen, or when it does not open, only the way to follow by hand is said. */
@Composable
private fun PermissionDialog(settings: Intent?, updates: UpdateFlow) {
    val context = LocalContext.current
    var screen by remember(settings) { mutableStateOf(settings) }
    // Back from the settings, reached by the button or by hand.
    LifecycleResumeEffect(updates) {
        updates.permissionReturned()
        onPauseOrDispose { }
    }
    val later = DialogAction(stringResource(Res.string.update_later), updates::dismiss)
    val open = screen?.let { intent ->
        DialogAction(stringResource(Res.string.update_permission_open)) { if (!context.open(intent)) screen = null }
    }
    UpdateDialog(
        title = stringResource(Res.string.update_permission_title),
        message = stringResource(if (open != null) Res.string.update_permission_message else Res.string.update_permission_manual),
        actions = listOfNotNull(open, later),
        onBack = updates::dismiss,
    )
}

/** Starts the system's confirmation once, from the activity in front: Android 10 and later block it from the background. */
@Composable
private fun ConfirmationLauncher(confirmation: Intent?, updates: UpdateFlow) {
    val context = LocalContext.current
    LifecycleResumeEffect(confirmation, updates) {
        if (confirmation != null) updates.confirmationLaunched(started = context.open(confirmation))
        onPauseOrDispose { }
    }
}

@Composable
private fun ProgressDialog(message: String, updates: UpdateFlow) = UpdateDialog(
    title = stringResource(Res.string.update_running_title),
    message = message,
    actions = listOf(DialogAction(stringResource(Res.string.update_cancel), updates::dismiss)),
    onBack = updates::dismiss,
)

@Composable
private fun FailureDialog(message: String, updates: UpdateFlow, canRetry: Boolean) = UpdateDialog(
    title = stringResource(Res.string.update_failed_title),
    message = message,
    actions = listOfNotNull(
        if (canRetry) DialogAction(stringResource(Res.string.update_retry), updates::install) else null,
        DialogAction(stringResource(Res.string.update_close), updates::dismiss),
    ),
    onBack = updates::dismiss,
)

private class DialogAction(val label: String, val onClick: () -> Unit)

/** One step: a title, a message, and its buttons, the first one focused. */
@Composable
private fun UpdateDialog(title: String, message: String, actions: List<DialogAction>, onBack: () -> Unit) {
    CadranDialog(onBack, Modifier.asking(title, message)) {
        // The app's sign tells this dialog from one of the system's.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            BrandSign(24.dp)
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Text(message, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val first = remember { FocusRequester() }
            actions.forEachIndexed { index, action ->
                key(action.label) {
                    Button(
                        onClick = action.onClick,
                        modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                        colors = cadranButtonColors(),
                    ) { Text(action.label) }
                }
            }
            LaunchedEffect(actions.first().label) { first.requestFocus() }
        }
    }
}

/** Whether the screen of [intent] opened; a device may announce one it does not have, or keep it to itself. */
private fun Context.open(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
