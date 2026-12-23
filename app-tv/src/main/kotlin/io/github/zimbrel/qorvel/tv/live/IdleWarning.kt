package io.github.zimbrel.qorvel.tv.live

import android.view.Gravity
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.idle_stop_help
import io.github.zimbrel.qorvel.resources.idle_stop_left
import io.github.zimbrel.qorvel.resources.idle_stop_title
import io.github.zimbrel.qorvel.tv.ui.InDeviceDensity
import io.github.zimbrel.qorvel.tv.ui.ReducedByMargin
import io.github.zimbrel.qorvel.tv.ui.inScreenMargin
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

import org.jetbrains.compose.resources.stringResource

/**
 * Over any screen, in a window of its own at the top which takes every key: it says in how long playback stops, [left], and any key
 * gives it back with [onKey] as the key comes up. Down, it would leave the key's coming up to the screen under it.
 */
@Composable
internal fun IdleWarning(left: Duration, onKey: () -> Unit) {
    val currentOnKey by rememberUpdatedState(onKey)
    InDeviceDensity {
        Dialog({ currentOnKey() }, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {
                window?.setDimAmount(0f)
                window?.setGravity(Gravity.TOP)
            }
            ReducedByMargin {
                val shape = RoundedCornerShape(CadranRadius.Card)
                val accent = MaterialTheme.colorScheme.primary
                val focus = remember { FocusRequester() }
                WithBoundedText {
                    Surface(
                        Modifier
                            .inScreenMargin()
                            .padding(top = 24.dp)
                            .width(WIDTH)
                            .border(1.dp, accent, shape)
                            .testTag(IDLE_WARNING_TAG)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyUp) currentOnKey()
                                true
                            }
                            .focusRequester(focus)
                            .focusable(),
                        shape = shape,
                        colors = SurfaceDefaults.colors(containerColor = CadranColors.Banner, contentColor = CadranColors.Text),
                    ) {
                        // Said once as it comes, the seconds aside: they would be read again each time they change.
                        Column(
                            Modifier.padding(horizontal = 24.dp, vertical = 16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                            Arrangement.spacedBy(6.dp),
                        ) {
                            Text(stringResource(Res.string.idle_stop_title), style = cadranTitle(24.sp), maxLines = 1)
                            Text(
                                stringResource(Res.string.idle_stop_left, LocalFormats.current.number(left.wholeSecondsUp())),
                                Modifier.semantics(mergeDescendants = true) {},
                                color = accent,
                                style = cadranText(16.sp),
                                maxLines = 2,
                            )
                            Text(stringResource(Res.string.idle_stop_help), color = CadranColors.TextSecondary, style = cadranText(13.sp), maxLines = 2)
                        }
                    }
                }
                LaunchedEffect(focus) { focus.requestFocus() }
            }
        }
    }
}

/** The seconds left, the one under way counted whole. */
private fun Duration.wholeSecondsUp(): Long = (inWholeMilliseconds + 999) / 1000

private val WIDTH = 520.dp

internal const val IDLE_WARNING_TAG = "idle-warning"
