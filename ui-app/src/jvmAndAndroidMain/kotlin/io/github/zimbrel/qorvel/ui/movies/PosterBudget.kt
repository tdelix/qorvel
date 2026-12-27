package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.logo.DownloadGate
import io.github.zimbrel.qorvel.tv.logo.LogoBudget
import io.github.zimbrel.qorvel.ui.OnceClosed
import kotlinx.coroutines.flow.first

/** What the posters may take at a render level, apart from the logos: a wall of them is not to send away those of the list. The TV's, until both read this one. */
fun posterBudget(level: RenderLevel): LogoBudget = when (level) {
    RenderLevel.LIGHT -> LogoBudget(decodePx = 480, memoryBytes = 4 * MIB, diskBytes = 24 * MIB, downloads = DOWNLOADS, inHalf = true)
    RenderLevel.STANDARD -> LogoBudget(decodePx = 800, memoryBytes = 16 * MIB, diskBytes = 64 * MIB, downloads = DOWNLOADS)
    RenderLevel.RICH -> LogoBudget(decodePx = 1200, memoryBytes = 32 * MIB, diskBytes = 128 * MIB, downloads = DOWNLOADS)
}

/**
 * Posters are downloaded while nothing plays, whatever the connections of the source, and in front alone. One that was stopped for it is
 * asked for again after, by the screen that waits still. Beside a stream that does not close it is not asked for, and comes the next time
 * it is in sight. The TV's but for [OnceClosed], until both read this one.
 */
fun posterGate(priority: OnceClosed) = DownloadGate { download ->
    var isOver = false
    while (!isOver) {
        priority.plays.first { !it }
        isOver = try {
            priority.unlessPlaying(download)
        } catch (_: NetException.Behind) {
            // The next request waits for the app to be in front.
            false
        }
    }
}

private const val MIB = 1024L * 1024
private const val DOWNLOADS = 2
