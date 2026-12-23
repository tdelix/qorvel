package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.overlay.Channel

/**
 * The order of the channels watched last as the screens show it: read again as the list or the guide opens over the whole screen, kept
 * while they stay open and while a channel has the whole screen, for no line to move under the remote nor in the zap, unless the history
 * is emptied. A channel kept a
 * while in the window of the list counts as watched meanwhile. Starts with [initial], read before the first screen.
 */
internal class RecentOrder(initial: List<Channel>) {
    private var shown = initial
    private var wasBrowsing = false

    /** The order to show, [isBrowsing] being whether the list or the guide is open, [latest] the history as it is now. */
    fun at(isBrowsing: Boolean, latest: List<Channel>): List<Channel> {
        // Cleared: nothing is left to keep in place.
        if ((isBrowsing && !wasBrowsing) || (latest.isEmpty() && shown.isNotEmpty())) shown = latest
        wasBrowsing = isBrowsing
        return shown
    }
}
