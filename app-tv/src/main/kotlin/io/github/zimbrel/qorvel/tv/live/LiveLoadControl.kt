package io.github.zimbrel.qorvel.tv.live

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl

/**
 * How much of a live channel is loaded: it starts on [LIVE_START_MS], half of what Media3 waits for, for a zap to be short. All the rest
 * is Media3's own, what a channel that ran out waits for above all: started again on as little, a poor network would stop it at every
 * moment.
 */
@OptIn(UnstableApi::class)
internal fun liveLoadControl(): LoadControl = DefaultLoadControl.Builder()
    .setBufferDurationsMsForStreaming(
        DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
        DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
        LIVE_START_MS,
        DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    )
    .build()

/** What a channel has loaded before it starts, in milliseconds. */
internal const val LIVE_START_MS = 500
