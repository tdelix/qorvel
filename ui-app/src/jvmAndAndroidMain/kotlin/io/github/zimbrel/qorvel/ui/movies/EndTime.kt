package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay

/** The clock of the device: the pictures of the tests have one of their own. */
val LocalDeviceClock = staticCompositionLocalOf<Clock> { Clock.System }

/**
 * The minute in which what plays ends, were it to go on from now without a stop: later as long as it is paused or waits. Null while
 * [remainingMs], what is left of it, is. What reads it is drawn again when that minute changes, however often what is left does.
 */
@Composable
fun rememberEnd(remainingMs: () -> Long?): State<Instant?> {
    val clock = LocalDeviceClock.current
    val remaining by rememberUpdatedState(remainingMs)
    // What is left says nothing of the time that goes by while it stays as it is.
    var ticks by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(TICK)
            ticks++
        }
    }
    return remember(clock) {
        val end = EndMinute()
        derivedStateOf { ticks.let { end.of(clock.now(), remaining()) } }
    }
}

/**
 * The minute a movie ends in. Where it is and what time it is are not read together: an end by the turn of a minute would go from one to
 * the other and back, so that it leaves a minute only once clearly out of it.
 */
internal class EndMinute {
    private var last: Instant? = null

    fun of(now: Instant, remainingMs: Long?): Instant? {
        val end = remainingMs?.let { Instant.fromEpochMilliseconds(now.toEpochMilliseconds() + it.coerceAtLeast(0)) }
        val stays = last?.let { end != null && end >= it - SLACK && end < it + 1.minutes + SLACK } == true
        if (!stays) last = end?.let { Instant.fromEpochSeconds(it.epochSeconds.floorDiv(60) * 60) }
        return last
    }

    private companion object {
        val SLACK = 2.seconds
    }
}

private val TICK = 1.seconds
