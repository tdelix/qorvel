package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What the app shows over its data, opened here: [content], or why they did not open, with the way to try again. A damaged database is replaced
 * by an empty one once the viewer agreed to it, never by itself. [onRetry] is called before they are opened again.
 */
@Composable
fun OverItsData(data: AppData, modifier: Modifier = Modifier, onRetry: () -> Unit = {}, content: @Composable () -> Unit) {
    val flow = data.sourceFlow
    // Each new activity says so to the sources: the first time they open, the form or the first source; the next times nothing changes.
    LaunchedEffect(flow) { flow.start("") }
    when (val state = flow.state.collectAsState().value) {
        is SourceState.Unavailable -> UnavailableScreen(state, { onRetry(); flow.retry() }, if (data.canStartOver) flow::startOver else null, modifier)
        else -> {
            content()
            LaunchedEffect(data) { data.firstScreenShown() }
        }
    }
}

/** The data did not open, and why. For a damaged database [onStartOver], confirmed, starts over with an empty one; null where it cannot. */
@Composable
internal fun UnavailableScreen(state: SourceState.Unavailable, onRetry: () -> Unit, onStartOver: (() -> Unit)?, modifier: Modifier = Modifier) {
    var isAsking by remember { mutableStateOf(false) }
    BackStep(isAsking) { isAsking = false }
    if (isAsking && onStartOver != null) {
        StartOverQuestion(onCancel = { isAsking = false }, onConfirm = { isAsking = false; onStartOver() }, modifier)
        return
    }
    ScreenMessage(modifier) {
        ScreenTitle(stringResource(Res.string.data_error_title))
        ScreenBody(stringResource(messageOf(state.reason)), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (state.reason.canRetry) ScreenAction(stringResource(if (state.retrying) Res.string.data_retrying else Res.string.data_retry), onRetry)
        if (onStartOver != null && state.reason.canStartOver) ScreenOtherAction(stringResource(Res.string.data_start_over)) { if (!state.retrying) isAsking = true }
    }
}

@Composable
internal fun StartOverQuestion(onCancel: () -> Unit, onConfirm: () -> Unit, modifier: Modifier = Modifier) {
    ScreenMessage(modifier) {
        ScreenTitle(stringResource(Res.string.data_start_over_title))
        ScreenBody(stringResource(Res.string.data_start_over_message))
        ScreenAction(stringResource(Res.string.data_start_over_cancel), onCancel)
        ScreenOtherAction(stringResource(Res.string.data_start_over), onConfirm)
    }
}

private fun messageOf(reason: DataFailure): StringResource = when (reason) {
    DataFailure.STORAGE_FULL -> Res.string.data_error_space
    DataFailure.DAMAGED -> Res.string.data_error_damaged
    DataFailure.NOT_SET_ASIDE -> Res.string.data_error_not_set_aside
    DataFailure.DAMAGED_IN_USE -> Res.string.data_error_in_use
    DataFailure.NEWER -> Res.string.data_error_newer
    DataFailure.OTHER -> Res.string.data_error_other
}
