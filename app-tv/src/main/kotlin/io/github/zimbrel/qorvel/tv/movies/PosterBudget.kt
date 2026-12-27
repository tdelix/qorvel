package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.logo.DownloadGate
import io.github.zimbrel.qorvel.tv.logo.LogoBudget
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlinx.coroutines.flow.first

/** What the posters may take at a render level, apart from the logos: a wall of them is not to send away those of the list. */
internal fun posterBudget(level: RenderLevel): LogoBudget = when (level) {
    RenderLevel.LIGHT -> LogoBudget(decodePx = 480, memoryBytes = 4 * MIB, diskBytes = 24 * MIB, downloads = DOWNLOADS, inHalf = true)
    RenderLevel.STANDARD -> LogoBudget(decodePx = 800, memoryBytes = 16 * MIB, diskBytes = 64 * MIB, downloads = DOWNLOADS)
    RenderLevel.RICH -> LogoBudget(decodePx = 1200, memoryBytes = 32 * MIB, diskBytes = 128 * MIB, downloads = DOWNLOADS)
}

/**
 * Posters are downloaded while nothing plays, whatever the connections of the source, and in front alone. One that was stopped for it is
 * asked for again after, by the screen that waits still.
 */
internal fun posterGate(priority: PlaybackPriority) = DownloadGate { download ->
    var isOver = false
    while (!isOver) {
        priority.plays.first { !it }
        isOver = try {
            priority.unlessPlaying(refresh = download)
        } catch (_: NetException.Behind) {
            // The next request waits for the app to be in front.
            false
        }
        if (!isOver) priority.awaitNextPlayIfStreamStuck()
    }
}

private const val MIB = 1024L * 1024
private const val DOWNLOADS = 2
