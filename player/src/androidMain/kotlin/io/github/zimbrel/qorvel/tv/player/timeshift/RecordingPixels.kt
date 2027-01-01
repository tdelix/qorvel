package io.github.zimbrel.qorvel.tv.player.timeshift

import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.player.media3.LightRenderersFactory

/** The largest picture a device at [level] shows well: no software decoding beyond 1080p on a light one. */
fun recordingPixels(level: RenderLevel): Long? = when (level) {
    RenderLevel.LIGHT -> LightRenderersFactory.PIXELS_1080P.toLong()
    RenderLevel.STANDARD, RenderLevel.RICH -> null
}
