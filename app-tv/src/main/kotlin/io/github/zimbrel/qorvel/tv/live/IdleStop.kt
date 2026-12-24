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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import io.github.zimbrel.qorvel.core.device.IdleCount
import io.github.zimbrel.qorvel.core.device.IdleStep
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.idle_stop_help
import io.github.zimbrel.qorvel.resources.idle_stop_left
import io.github.zimbrel.qorvel.resources.idle_stop_title
import io.github.zimbrel.qorvel.tv.remote.RemoteTouches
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
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

import org.jetbrains.compose.resources.stringResource

/** What stops playback once nobody touched the remote for a while. */
class IdleSource(
    /** After how many hours, now and each time it changes; null for never. */
    val hours: Flow<Int?>,
    val touches: RemoteTouches,
    /** Whether another window is told over the screen, read as a state: the warning waits for it to go. */
    val isHeld: () -> Boolean = { false },
)

/** Whether the picture of [state] is still, which lets the device sleep: nobody is watching it go on. */
internal fun isStill(state: LiveState<*>, playback: LivePlayback): Boolean =
    state.paused || playback == LivePlayback.Held || playback is LivePlayback.Failed || playback is LivePlayback.Blocked

/**
 * Counts the time [wanted] plays with nobody at the remote, a still picture aside, and stops it after the delay of [source] and a minute
 * of warning, unless a key comes meanwhile.
 */
internal class IdleStop(private val source: IdleSource, private val wanted: StateFlow<LiveState<*>>, private val playback: StateFlow<LivePlayback>) {
    /** What is left before playback stops, while the warning shows; null without it. */
    var left by mutableStateOf<Duration?>(null)
        private set

    /** Until cancelled: as long as the app is in front, from nothing each time. [onStop] is told once the time is out. */
    suspend fun run(onStop: () -> Unit) {
        val elapsed = source.touches.elapsed
        val count = IdleCount(elapsed())
        var pressed: Long? = null
        val plays = combine(wanted, playback) { state, plays -> !isStill(state, plays) }
        val shows = combine(plays, snapshotFlow { source.isHeld() }) { isPlaying, isHeld -> isPlaying && !isHeld }.distinctUntilChanged()
        try {
            combine(source.hours, source.touches.presses, shows, ::Triple).collectLatest { (hours, presses, counts) ->
                val now = elapsed()
                if (pressed != null && presses != pressed) count.reset(source.touches.lastAt)
                pressed = presses
                if (counts) count.run(now) else count.hold(now)
                left = null
                val limit = hours?.hours
                if (limit == null || !counts) return@collectLatest
                while (true) {
                    when (val step = count.step(elapsed(), limit)) {
                        is IdleStep.Wait -> {
                            left = null
                            // Read again at each step: the time asleep or behind is not that of the coroutines.
                            delay(step.left.coerceAtMost(STEP))
                        }
                        is IdleStep.Warn -> {
                            left = step.left
                            // Until the next whole second.
                            delay((step.left.inWholeMilliseconds % 1000).milliseconds.takeIf { it.isPositive() } ?: STEP)
                        }
                        IdleStep.Stop -> {
                            left = null
                            onStop()
                            awaitCancellation()
                        }
                    }
                }
            }
        } finally {
            left = null
        }
    }

    fun touch() = source.touches.touch()
}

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

/** The longest wait between two looks at the time elapsed. */
private val STEP = 1.seconds

internal const val IDLE_WARNING_TAG = "idle-warning"
