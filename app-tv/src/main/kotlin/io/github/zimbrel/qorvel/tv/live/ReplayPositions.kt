package io.github.zimbrel.qorvel.tv.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.zimbrel.qorvel.core.device.PositionWrites
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.device.inFront
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Where the position of the replay that plays is kept: [elapsed] is the time since the device started, never its hour. */
class PositionSink(val elapsed: () -> Duration, val write: (Duration) -> Unit) {
    /** How far the replay on the screen was seen, null without a screen that plays. */
    var seen: () -> Duration? = { null }
}

/**
 * Keeps how far the replay of [wanted] was seen, as long as the app is in front: when it starts, when it is paused, every few seconds
 * as [PositionWrites] decides while it plays, and when the app is left. Nothing runs for a live channel, nor behind.
 */
@Composable
internal fun ReplayPositions(wanted: StateFlow<LiveState<Channel>>, played: StateFlow<Duration>, sink: PositionSink) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val writes = remember(sink) { PositionWrites(sink.elapsed) }
    DisposableEffect(played, sink) {
        val seen = { played.value }
        sink.seen = seen
        onDispose { if (sink.seen === seen) sink.seen = { null } }
    }
    LaunchedEffect(wanted, played, sink, lifecycle) {
        // Past an absence too: the replay that comes back is no new one.
        var before: LiveReplay? = null
        lifecycle.inFront().collectLatest { inFront ->
            if (!inFront) return@collectLatest
            try {
                coroutineScope {
                    // A new replay, and each pause of it.
                    launch {
                        wanted.map { it.replay to it.paused }.distinctUntilChanged().collect { (replay, paused) ->
                            val isStart = replay != null && replay !== before
                            before = replay
                            if (replay != null && (isStart || paused)) {
                                // A new replay counts from where it was asked to start: the player may not have said so yet.
                                val at = if (isStart) replay.startAt else played.value
                                if (writes.onEvent(at)) sink.write(at)
                            }
                        }
                    }
                    launch {
                        while (true) {
                            delay(TICK)
                            val state = wanted.value
                            if (state.replay != null && !state.paused && writes.onTick(played.value)) sink.write(played.value)
                        }
                    }
                }
            } catch (e: CancellationException) {
                // The app was left: where it stood is kept for the next time.
                if (wanted.value.replay != null) sink.write(played.value)
                throw e
            }
        }
    }
}

private val TICK = 5.seconds
