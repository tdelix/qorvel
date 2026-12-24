package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.overlay.Channel

/**
 * The order of the channels watched last as the screens show it: read again as the list or the guide opens over the whole screen, kept
 * while they stay open and while a channel has the whole screen, for no line to move under the remote nor in the zap, unless the history
 * is emptied. A channel kept a while in the window of the list counts as watched meanwhile. One that is taken out of them leaves at once, and
 * comes back where it was as long as the order is kept. Starts with [initial], read before the first screen.
 */
internal class RecentOrder(initial: List<Channel>) {
    private var kept = initial
    private var left: Set<Channel> = emptySet()
    private var shown = initial
    private var wasBrowsing = false

    /** The order to show, [isBrowsing] being whether the list or the guide is open, [latest] the history as it is now, without those [removed]. */
    fun at(isBrowsing: Boolean, latest: List<Channel>, removed: Set<Channel> = emptySet()): List<Channel> {
        // Cleared: nothing is left to keep in place.
        val read = if ((isBrowsing && !wasBrowsing) || (latest.isEmpty() && kept.isNotEmpty())) latest else kept
        wasBrowsing = isBrowsing
        if (read !== kept || removed != left) shown = if (read.any { it in removed }) read - removed else read
        kept = read
        left = removed
        return shown
    }
}
