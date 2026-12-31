package io.github.zimbrel.qorvel.tv.player.timeshift

import io.github.zimbrel.qorvel.core.device.RenderLevel
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** How long the pause buffer holds at [level]: the weaker the device, the less it writes to its storage. */
fun bufferDuration(level: RenderLevel): Duration = when (level) {
    RenderLevel.LIGHT -> 15.minutes
    RenderLevel.STANDARD -> 60.minutes
    RenderLevel.RICH -> 120.minutes
}
