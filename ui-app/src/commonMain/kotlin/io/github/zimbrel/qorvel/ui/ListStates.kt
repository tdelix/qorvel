package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_add_source
import io.github.zimbrel.qorvel.resources.app_failed_line
import io.github.zimbrel.qorvel.resources.app_failed_text
import io.github.zimbrel.qorvel.resources.app_failed_title
import io.github.zimbrel.qorvel.resources.app_first_text
import io.github.zimbrel.qorvel.resources.app_first_title
import io.github.zimbrel.qorvel.resources.app_preparing
import io.github.zimbrel.qorvel.resources.app_retry
import io.github.zimbrel.qorvel.resources.brand_sign
import io.github.zimbrel.qorvel.resources.data_error_damaged
import io.github.zimbrel.qorvel.resources.data_error_in_use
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
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val MinTouch = 48.dp

/** The first opening, before any source: one main action. Adding a source comes with its own story; until then [onAdd] is the caller's. */
@Composable
fun NoSourceScreen(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    Message(modifier) {
        Image(painterResource(Res.drawable.brand_sign), contentDescription = null, modifier = Modifier.size(72.dp))
        Title(stringResource(Res.string.app_first_title))
        Body(stringResource(Res.string.app_first_text))
        Action(stringResource(Res.string.app_add_source), onAdd)
    }
}

/** The list is being prepared: a line, and grey rows where the channels will be. Nothing to press. */
@Composable
fun PreparingScreen(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().semantics { liveRegion = LiveRegionMode.Polite }) {
        BasicText(
            stringResource(Res.string.app_preparing),
            style = style(14, CadranColors.TextSecondary),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
        )
        SKELETON_WIDTHS.forEach { SkeletonRow(it) }
    }
}

/** An update failed and no list exists yet: the whole screen says so, with the one action. */
@Composable
fun UpdateFailedScreen(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Message(modifier) {
        Title(stringResource(Res.string.app_failed_title))
        Body(stringResource(Res.string.app_failed_text))
        Action(stringResource(Res.string.app_retry), onRetry)
    }
}

/** An update failed but a list is shown: one line above it, and the action; the list stays. */
@Composable
fun UpdateFailedLine(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(CadranColors.Surface).padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BasicText(stringResource(Res.string.app_failed_line), style = style(13, CadranColors.Text), modifier = Modifier.weight(1f).padding(vertical = 10.dp))
        Box(
            Modifier.heightIn(min = MinTouch).clickable(role = Role.Button, onClick = onRetry),
            contentAlignment = Alignment.Center,
        ) { BasicText(stringResource(Res.string.app_retry), style = style(13, LocalUiAppColors.current.accent, FontWeight.Bold)) }
    }
}

/**
 * What the app shows over its data, opened here: [content], or why they did not open, with the way to try again. A damaged database is replaced
 * by an empty one once the viewer agreed to it, never by itself.
 */
@Composable
fun OverItsData(data: AppData, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val flow = data.sourceFlow
    // Each new activity says so to the sources: the first time they open, the form or the first source; the next times nothing changes.
    LaunchedEffect(flow) { flow.start("") }
    when (val state = flow.state.collectAsState().value) {
        is SourceState.Unavailable -> UnavailableScreen(state, flow::retry, if (data.canStartOver) flow::startOver else null, modifier)
        else -> content()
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
    Message(modifier) {
        Title(stringResource(Res.string.data_error_title))
        Body(stringResource(messageOf(state.reason)), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Action(stringResource(if (state.retrying) Res.string.data_retrying else Res.string.data_retry), onRetry)
        if (onStartOver != null && state.reason.canStartOver) OtherAction(stringResource(Res.string.data_start_over)) { if (!state.retrying) isAsking = true }
    }
}

@Composable
internal fun StartOverQuestion(onCancel: () -> Unit, onConfirm: () -> Unit, modifier: Modifier = Modifier) {
    Message(modifier) {
        Title(stringResource(Res.string.data_start_over_title))
        Body(stringResource(Res.string.data_start_over_message))
        Action(stringResource(Res.string.data_start_over_cancel), onCancel)
        OtherAction(stringResource(Res.string.data_start_over), onConfirm)
    }
}

private fun messageOf(reason: DataFailure): StringResource = when (reason) {
    DataFailure.STORAGE_FULL -> Res.string.data_error_space
    DataFailure.DAMAGED -> Res.string.data_error_damaged
    DataFailure.NOT_SET_ASIDE -> Res.string.data_error_not_set_aside
    DataFailure.DAMAGED_IN_USE -> Res.string.data_error_in_use
    DataFailure.OTHER -> Res.string.data_error_other
}

@Composable
private fun Message(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun Title(text: String) =
    BasicText(text, style = style(22, CadranColors.Text, FontWeight.ExtraBold, TextAlign.Center), modifier = Modifier.semantics { heading() })

@Composable
private fun Body(text: String, modifier: Modifier = Modifier) = BasicText(text, modifier, style(15, CadranColors.TextSecondary, align = TextAlign.Center))

@Composable
private fun Action(text: String, onClick: () -> Unit) {
    val accent = LocalUiAppColors.current.accent
    Box(
        Modifier.heightIn(min = MinTouch).background(accent, RoundedCornerShape(CORNER)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(text, style = style(15, CadranColors.OnAccent, FontWeight.Bold)) }
}

/** Beside the main one, and less than it. */
@Composable
private fun OtherAction(text: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = MinTouch).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(text, style = style(15, CadranColors.Text, FontWeight.Bold)) }
}

@Composable
private fun SkeletonRow(width: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(CadranColors.Surface, CircleShape))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Bar(width / 100f)
            Bar((width - 22) / 100f)
        }
    }
}

@Composable
private fun Bar(fraction: Float) = Box(Modifier.fillMaxWidth(fraction).heightIn(min = 10.dp).background(CadranColors.SurfaceActive, RoundedCornerShape(4.dp)))

@Composable
private fun style(size: Int, color: androidx.compose.ui.graphics.Color, weight: FontWeight = FontWeight.Normal, align: TextAlign = TextAlign.Unspecified) =
    TextStyle(color = color, fontSize = size.sp, fontWeight = weight, textAlign = align, fontFamily = LocalUiAppFont.current)

private val SKELETON_WIDTHS = listOf(70, 48, 60, 82, 54, 66)
private val CORNER = 10.dp
