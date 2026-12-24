package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.tv.guide.MoreSign
import io.github.zimbrel.qorvel.tv.remote.LongBackThroughDialog
import io.github.zimbrel.qorvel.tv.remote.TouchedThrough
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText

/**
 * [content] over the screen, which keeps none of the keys meanwhile; [modifier] places it. It scrolls where large texts need more room.
 * Back closes it by [onBack]; a long one goes on to live from there. So does Left, once nothing is on that side of what has the focus: at once
 * from buttons one above another, from the first one of a row, from the start of a field.
 *
 * @param margin what is left above and under it, at least: none where [modifier] says it.
 * @param isDimmed whether the screen under it is darkened: not when it is to be looked at.
 * @param title what stays at the top while the rest scrolls, for what may be long: arrows then say that there is more above or below.
 * @param closesOnLeft not where values are to be chosen: Left is not to give up the one the remote is on.
 */
@Composable
internal fun CadranDialog(onBack: () -> Unit, modifier: Modifier = Modifier, margin: Dp = 24.dp, isDimmed: Boolean = true, closesOnLeft: Boolean = true, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    // A window starts again from the language of the device, whatever the one chosen.
    val configuration = LocalConfiguration.current
    InDeviceDensity {
        Dialog(onBack, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            if (!isDimmed) SideEffect { window?.setDimAmount(0f) }
            TouchedThrough(window)
            LongBackThroughDialog(window, onClose = onBack)
            val stepBack = rememberStepBackPast(onBack).takeIf { closesOnLeft }
            CompositionLocalProvider(LocalConfiguration provides configuration, LocalStepBack provides stepBack) {
                ReducedByMargin {
                    Surface(
                        modifier = Modifier.inScreenMargin().padding(vertical = margin).then(modifier).width(DIALOG_WIDTH),
                        shape = RoundedCornerShape(CadranRadius.Card),
                        colors = SurfaceDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    ) {
                        WithBoundedText {
                            val keys = Modifier.onKeyEvent { stepBack?.onKey(it) == true }
                            if (title == null) {
                                Column(keys.verticalScroll(rememberScrollState()).padding(MARGIN), verticalArrangement = Arrangement.spacedBy(SPACING), content = content)
                            } else {
                                Column {
                                    Text(title, Modifier.padding(start = MARGIN, top = MARGIN, end = MARGIN), style = MaterialTheme.typography.titleLarge)
                                    UnderTitle(keys, content)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** [content] between the arrows that say there is more. */
@Composable
private fun UnderTitle(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) = Box {
    val scroll = rememberScrollState()
    // The remote on the first or the last line may leave that much beyond it: nothing.
    val beyond = with(LocalDensity.current) { GROWTH.roundToPx() }
    val hasAbove by remember(scroll, beyond) { derivedStateOf { scroll.value > beyond } }
    val hasBelow by remember(scroll, beyond) { derivedStateOf { scroll.maxValue - scroll.value > beyond } }
    Column(
        modifier.padding(top = SPACING - GROWTH, bottom = MARGIN - GROWTH).verticalScroll(scroll).padding(horizontal = MARGIN, vertical = GROWTH),
        verticalArrangement = Arrangement.spacedBy(SPACING), content = content,
    )
    if (hasAbove) MoreSign(isUp = true, Modifier.align(Alignment.TopCenter).testTag(DIALOG_MORE_ABOVE_TAG), behind = Color.Transparent)
    if (hasBelow) MoreSign(isUp = false, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).testTag(DIALOG_MORE_BELOW_TAG), behind = Color.Transparent)
}

private val DIALOG_WIDTH = 480.dp

private val MARGIN = 24.dp
private val SPACING = 16.dp

/** What scrolls with [content] at each end, for a line that grows under the remote; the arrows are in the rest of the margins, which stay. */
private val GROWTH = 4.dp

internal const val DIALOG_MORE_ABOVE_TAG = "dialog-more-above"
internal const val DIALOG_MORE_BELOW_TAG = "dialog-more-below"
