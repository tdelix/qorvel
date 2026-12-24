package io.github.zimbrel.qorvel.tv.device

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.SlowFrameTally
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.render_bench_row
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/** How long the witness list scrolls; our choice, short enough for a first launch (under 5 s). */
val BENCH_DURATION = 3.seconds

/** Test tag of the witness list. */
const val BENCH_TAG = "render-bench"

private const val WITNESS_ROWS = 300
private const val SPEED_DP_PER_SECOND = 1_500f
private const val NANOS_PER_SECOND = 1_000_000_000f

// How much of its colour a witness row keeps over the background.
private const val ROW_STRENGTH = 0.3f

/**
 * The first-launch bench: scrolls a witness list for [BENCH_DURATION], one step per
 * frame, and gives [onResult] the share of slow frames ([SlowFrameTally]), or null when it fails. Left
 * before the end, it gives nothing: the bench runs again at the next launch. Cut by the background, where no
 * frame is drawn, it starts over once back in front: the gap would count as one slow frame and end the
 * bench on a few others.
 *
 * The backdrop of the preparation screen: rows are drawn in colours already mixed with the background, with
 * no layer nor veil over them, so that the frames measured are those of a plain channel list.
 */
@Composable
internal fun FrameBench(
    onResult: (Double?) -> Unit,
    modifier: Modifier = Modifier,
    measure: suspend (LazyListState) -> Double? = rememberScrollMeasure(),
) {
    val state = rememberLazyListState()
    val result by rememberUpdatedState(onResult)
    val measured by rememberUpdatedState(measure)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) {
        var done = false
        lifecycle.inFront().collectLatest { inFront ->
            if (!inFront || done) return@collectLatest
            state.requestScrollToItem(0)
            val share = shareOrNull { measured(state) }
            done = true
            result(share)
        }
    }
    LazyColumn(
        state = state,
        userScrollEnabled = false,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxSize()
            // Three hundred made-up channels are nothing to read aloud.
            .clearAndSetSemantics { testTag = BENCH_TAG }
            .padding(horizontal = 48.dp),
    ) {
        items(WITNESS_ROWS) { index -> WitnessRow(index + 1) }
    }
}

/** Whether the activity is in front, followed on the collector's own dispatcher, which frames come through. */
internal fun Lifecycle.inFront(): Flow<Boolean> =
    currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged()

/** A bench that fails has no result: it must not take the app down, nor keep it behind its screen. */
private suspend fun shareOrNull(measure: suspend () -> Double?): Double? = try {
    measure()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

@Composable
internal fun rememberScrollMeasure(): suspend (LazyListState) -> Double? {
    val speedPx = with(LocalDensity.current) { SPEED_DP_PER_SECOND.dp.toPx() }
    return remember(speedPx) { { state -> slowShareWhileScrolling(state, speedPx) } }
}

private suspend fun slowShareWhileScrolling(state: LazyListState, speedPx: Float): Double? {
    val tally = SlowFrameTally()
    val start = withFrameNanos { it }
    tally.record(start)
    var last = start
    while (true) {
        val now = withFrameNanos { it }
        tally.record(now)
        if (now - start >= BENCH_DURATION.inWholeNanoseconds) return tally.slowShare()
        state.dispatchRawDelta(speedPx * (now - last) / NANOS_PER_SECOND)
        last = now
    }
}

/** A channel row as the lists will draw it: a logo, a name, a programme bar. */
@Composable
private fun WitnessRow(number: Int) {
    val background = MaterialTheme.colorScheme.background
    fun dimmed(color: Color) = lerp(background, color, ROW_STRENGTH)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(dimmed(MaterialTheme.colorScheme.primary), MaterialTheme.shapes.small))
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(Res.string.render_bench_row, number),
                color = dimmed(MaterialTheme.colorScheme.onBackground),
                style = MaterialTheme.typography.titleMedium,
            )
            Box(
                Modifier.fillMaxWidth(fraction = (number % 5 + 3) / 8f).height(6.dp)
                    .background(dimmed(MaterialTheme.colorScheme.onSurfaceVariant)),
            )
        }
    }
}
