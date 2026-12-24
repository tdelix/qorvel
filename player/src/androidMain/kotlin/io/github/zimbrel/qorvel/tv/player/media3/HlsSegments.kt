package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.HlsManifest

/** Tells how long the segments of a stream last, for one that comes in some. Of one player, on its playback thread. */
@OptIn(UnstableApi::class)
class HlsSegments {
    private val window = Timeline.Window()

    /** The longest the playlist of what [timeline] plays announces, in microseconds; null for anything but HLS. */
    fun longestUs(timeline: Timeline): Long? {
        if (timeline.isEmpty) return null
        return (timeline.getWindow(0, window).manifest as? HlsManifest)?.mediaPlaylist?.targetDurationUs?.takeIf { it > 0 }
    }
}
