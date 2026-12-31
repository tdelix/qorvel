package io.github.zimbrel.qorvel.ui.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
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
import io.github.zimbrel.qorvel.resources.update_offer_message
import io.github.zimbrel.qorvel.resources.update_offer_title
import io.github.zimbrel.qorvel.resources.update_permission_manual
import io.github.zimbrel.qorvel.resources.update_permission_message
import io.github.zimbrel.qorvel.resources.update_permission_open
import io.github.zimbrel.qorvel.resources.update_permission_title
import io.github.zimbrel.qorvel.resources.update_retry
import io.github.zimbrel.qorvel.resources.update_running_title
import io.github.zimbrel.qorvel.tv.ui.text.megabytes
import io.github.zimbrel.qorvel.tv.ui.text.refusalText
import io.github.zimbrel.qorvel.tv.update.DownloadRefusal
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.UpdateState
import org.jetbrains.compose.resources.stringResource

/**
 * What [state] of [updates] says and offers to do, null when there is nothing to say. The screens of the system it needs, to allow the
 * installation then to confirm it, are opened from here: it is called as long as the message is there.
 *
 * @param number writes a number in the language of the screens.
 */
@Composable
fun updateMessage(state: UpdateState, updates: UpdateFlow, number: (Number) -> String): UpdateMessage? = when (state) {
    UpdateState.Idle -> null
    is UpdateState.Offered -> UpdateMessage(
        title = stringResource(Res.string.update_offer_title),
        message = stringResource(Res.string.update_offer_message, state.offer.versionName, number(megabytes(state.offer.size))),
        actions = listOf(
            UpdateAction(stringResource(Res.string.update_install), updates::install),
            UpdateAction(stringResource(Res.string.update_later), updates::dismiss),
        ),
        onBack = updates::dismiss,
    )
    is UpdateState.NeedsPermission -> permission(state.settings, updates)
    is UpdateState.Downloading -> progress(stringResource(Res.string.update_downloading, state.offer.versionName), updates)
    is UpdateState.Installing -> {
        ConfirmationLauncher(state.confirmation, updates)
        progress(stringResource(Res.string.update_installing, state.offer.versionName), updates)
    }
    is UpdateState.Refused -> failure(
        stringResource(refusalText(state.reason)),
        updates,
        canRetry = state.reason == DownloadRefusal.NETWORK || state.reason == DownloadRefusal.NO_SPACE,
    )
    is UpdateState.NotInstalled -> failure(
        stringResource(if (state.cancelled) Res.string.update_cancelled else Res.string.update_error_install),
        updates,
        canRetry = false,
    )
}

/** Without a [settings] screen, or when it does not open, only the way to follow by hand is said. */
@Composable
private fun permission(settings: Intent?, updates: UpdateFlow): UpdateMessage {
    val context = LocalContext.current
    var screen by remember(settings) { mutableStateOf(settings) }
    // Back from the settings, reached by the button or by hand.
    LifecycleResumeEffect(updates) {
        updates.permissionReturned()
        onPauseOrDispose { }
    }
    val later = UpdateAction(stringResource(Res.string.update_later), updates::dismiss)
    val open = screen?.let { intent ->
        UpdateAction(stringResource(Res.string.update_permission_open)) { if (!context.open(intent)) screen = null }
    }
    return UpdateMessage(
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
private fun progress(message: String, updates: UpdateFlow) = UpdateMessage(
    title = stringResource(Res.string.update_running_title),
    message = message,
    actions = listOf(UpdateAction(stringResource(Res.string.update_cancel), updates::dismiss)),
    onBack = updates::dismiss,
)

@Composable
private fun failure(message: String, updates: UpdateFlow, canRetry: Boolean) = UpdateMessage(
    title = stringResource(Res.string.update_failed_title),
    message = message,
    actions = listOfNotNull(
        if (canRetry) UpdateAction(stringResource(Res.string.update_retry), updates::install) else null,
        UpdateAction(stringResource(Res.string.update_close), updates::dismiss),
    ),
    onBack = updates::dismiss,
)

/** Whether the screen of [intent] opened; a device may announce one it does not have, or keep it to itself. */
private fun Context.open(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
