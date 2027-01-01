package io.github.zimbrel.qorvel.tv.sources

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.data_error_damaged
import io.github.zimbrel.qorvel.resources.data_error_in_use
import io.github.zimbrel.qorvel.resources.data_error_newer
import io.github.zimbrel.qorvel.resources.data_error_not_set_aside
import io.github.zimbrel.qorvel.resources.data_error_other
import io.github.zimbrel.qorvel.resources.data_error_space
import io.github.zimbrel.qorvel.resources.data_error_title
import io.github.zimbrel.qorvel.resources.data_retry
import io.github.zimbrel.qorvel.resources.data_retrying
import io.github.zimbrel.qorvel.resources.data_start_over
import io.github.zimbrel.qorvel.resources.data_start_over_cancel
import io.github.zimbrel.qorvel.resources.data_start_over_message
import io.github.zimbrel.qorvel.resources.data_start_over_title
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Says that the app's data did not open, and why. The first button, which keeps the focus meanwhile, opens it
 * again; for a damaged database a second one, confirmed, starts over with an empty one.
 */
@Composable
fun UnavailableScreen(state: SourceState.Unavailable, onRetry: () -> Unit, onStartOver: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    if (confirming) {
        ConfirmStartOver(onCancel = { confirming = false }, onConfirm = { confirming = false; onStartOver() })
        return
    }
    Message(
        title = stringResource(Res.string.data_error_title),
        text = stringResource(messageOf(state.reason)),
        action = stringResource(if (state.retrying) Res.string.data_retrying else Res.string.data_retry),
        onAction = onRetry,
        onStartOver = if (state.reason.canStartOver) ({ if (!state.retrying) confirming = true }) else null,
    )
}

/** The focus starts on giving up. */
@Composable
internal fun ConfirmStartOver(onCancel: () -> Unit, onConfirm: () -> Unit) {
    BackHandler(onBack = onCancel)
    Message(
        title = stringResource(Res.string.data_start_over_title),
        text = stringResource(Res.string.data_start_over_message),
        action = stringResource(Res.string.data_start_over_cancel),
        onAction = onCancel,
        onStartOver = onConfirm,
    )
}

/** A [title], a [text] and its buttons, [action] first and focused. */
@Composable
private fun Message(title: String, text: String, action: String, onAction: () -> Unit, onStartOver: (() -> Unit)?) {
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        WithBoundedText {
            Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    text,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onAction, Modifier.focusRequester(first), colors = cadranButtonColors()) { Text(action) }
                if (onStartOver != null) {
                    Button(onStartOver, colors = cadranButtonColors()) { Text(stringResource(Res.string.data_start_over)) }
                }
            }
        }
    }
    // After the button, which listens to its focus by then: it would not take its colour otherwise.
    LaunchedEffect(Unit) { first.requestFocus() }
}

private fun messageOf(reason: DataFailure): StringResource = when (reason) {
    DataFailure.STORAGE_FULL -> Res.string.data_error_space
    DataFailure.DAMAGED -> Res.string.data_error_damaged
    DataFailure.NOT_SET_ASIDE -> Res.string.data_error_not_set_aside
    DataFailure.DAMAGED_IN_USE -> Res.string.data_error_in_use
    DataFailure.NEWER -> Res.string.data_error_newer
    DataFailure.OTHER -> Res.string.data_error_other
}
