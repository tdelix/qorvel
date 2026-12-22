package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The time, in steps too small for a progress to jump: to be read when drawing, or through [rememberMinute]. */
@Composable
internal fun rememberNow(clock: Clock): State<Instant> {
    val now = remember(clock) { mutableStateOf(clock.now()) }
    LaunchedEffect(clock) {
        while (true) {
            now.value = clock.now()
            delay(STEP)
        }
    }
    return now
}

/** The minute [now] is in, which alone composes again what shows the time. */
@Composable
internal fun rememberMinute(now: State<Instant>): State<Instant> = remember(now) {
    derivedStateOf { Instant.fromEpochSeconds(now.value.epochSeconds.floorDiv(60) * 60) }
}

/** How much of the programme has aired, from 0 to 1; null without an end. */
internal fun ShownProgramme.progress(now: Instant): Float? = stop?.let { progress(start, it, now) }

internal fun progress(start: Instant, stop: Instant, now: Instant): Float? =
    if (stop > start) ((now - start) / (stop - start)).toFloat().coerceIn(0f, 1f) else null

private val STEP = 5.seconds
