package io.github.zimbrel.qorvel.tv.startup

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.StartupDial
import io.github.zimbrel.qorvel.tv.R
import kotlinx.coroutines.delay

/** Test tag of the dial over the screens while the app opens. */
internal const val STARTUP_COVER_TAG = "startup-cover"

/**
 * Whether the dial still covers the screens: until the first of them is shown, once. [onFirstScreen] then tells the system
 * the start is over (the activity's reportFullyDrawn), which times it up to there, not up to the dial.
 */
@Stable
internal class StartupCoverState(private val onFirstScreen: () -> Unit = {}) {
    internal val dial = StartupDial()

    var isShown by mutableStateOf(true)
        private set

    fun firstScreenShown() {
        dial.finish()
        isShown = false
        onFirstScreen()
    }
}

/** The dial of this activity's opening; none where the screens are composed without it, in tests. */
internal val LocalStartupCover = staticCompositionLocalOf<StartupCoverState?> { null }

/** Called by every screen the app may open on: the dial leaves it the screen, then and for good. */
@Composable
internal fun FirstScreenShown() {
    val cover = LocalStartupCover.current ?: return
    SideEffect { if (cover.isShown) cover.firstScreenShown() }
}

/**
 * Over the screens while the app opens, the brand's starting window carried on: its sign in the same place and at the same
 * size, the ticks of the dial lighting around it. Laid over the waits rather than in their place, they keep their keys and
 * their focus; dialogs, windows of their own, come above. [level] null: not read yet.
 */
@Composable
internal fun StartupCover(state: StartupCoverState, level: RenderLevel?) {
    if (!state.isShown) return
    var lit by remember { mutableIntStateOf(0) }
    LaunchedEffect(state, level) {
        while (true) {
            val now = withFrameMillis { it }
            lit = state.dial.lit(level, now)
            delay(state.dial.untilNext(level, now) ?: break)
        }
    }
    StartupDialDrawing(lit, Modifier.testTag(STARTUP_COVER_TAG))
}

/** The dial with [lit] ticks, on the brand's night blue whatever the background chosen: the starting window's. */
@Composable
internal fun StartupDialDrawing(lit: Int, modifier: Modifier = Modifier) {
    val name = stringResource(R.string.app_name)
    Box(
        modifier
            .fillMaxSize()
            .background(colorResource(R.color.ic_launcher_background))
            .clearAndSetSemantics {
                contentDescription = name
                progressBarRangeInfo = ProgressBarRangeInfo(lit.toFloat(), 0f..StartupDial.TICKS.toFloat(), StartupDial.TICKS - 1)
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(DIAL).drawBehind { drawTicks { it < lit } })
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(ICON))
    }
}

/** The ticks of the brand's dial, from the top on, over all there is to draw on; [isLit] is given the number of each, from 0. */
internal fun DrawScope.drawTicks(isLit: (Int) -> Boolean) {
    val unit = size.minDimension / GRID
    val tick = Size(TICK_WIDTH * unit, TICK_HEIGHT * unit)
    val topLeft = Offset(center.x - tick.width / 2, center.y - (GRID / 2 - TICK_TOP) * unit)
    val corner = CornerRadius(TICK_CORNER * unit)
    repeat(StartupDial.TICKS) { i ->
        rotate(i * 360f / StartupDial.TICKS) { drawRoundRect(if (isLit(i)) BRASS else UNLIT, topLeft, tick, corner) }
    }
}

// The icon's sign as the system's starting window centres it, 288 dp for its grid of 108, where the sign is scaled 0.62.
private val ICON = 288.dp
// The dial's grid of 100 carries the same sign scaled 0.5: one of its units is 288 / 108 x 0.62 / 0.5 dp.
private val DIAL = ICON * (100f / 108f * 0.62f / 0.5f)
private const val GRID = 100f
private const val TICK_WIDTH = 2.8f
private const val TICK_HEIGHT = 8f
private const val TICK_TOP = 4f
private const val TICK_CORNER = 1.3f
// The brand's, whatever the accent chosen.
private val BRASS = Color(0xFFD9A441)
private val UNLIT = Color(0xFF22344F)
