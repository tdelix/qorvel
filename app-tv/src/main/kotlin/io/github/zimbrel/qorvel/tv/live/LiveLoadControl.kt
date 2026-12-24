package io.github.zimbrel.qorvel.tv.live

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator
import io.github.zimbrel.qorvel.tv.player.media3.HlsSegments

/**
 * How much of a stream is loaded: it starts on [LIVE_START_MS], half of what Media3 waits for, for a zap to be short. All the rest is
 * Media3's own, what a channel that ran out waits for above all: started again on as little, a poor network would stop it at every moment.
 * What is kept of it leaves the app [APP_BYTES] of the [maxMemory] it may take, and while [isLight] is no more than [LIGHT_BUFFER_BYTES].
 *
 * @param segmentUs how long the segments of what plays last, null when it does not come in some.
 */
@OptIn(UnstableApi::class)
internal fun liveLoadControl(
    maxMemory: Long = Runtime.getRuntime().maxMemory(),
    segmentUs: (Timeline) -> Long? = HlsSegments()::longestUs,
    isLight: () -> Boolean = { false },
): LoadControl = LiveLoadControl(maxMemory, segmentUs, isLight)

/** The most the player keeps of a stream with a picture and a sound, in bytes, where the app may take [maxMemory]. */
@OptIn(UnstableApi::class)
internal fun mostKeptOfAStream(maxMemory: Long, isLight: Boolean): Long =
    minOf(sparedFor(maxMemory), if (isLight) LIGHT_BUFFER_BYTES else (DefaultLoadControl.DEFAULT_VIDEO_BUFFER_SIZE + DefaultLoadControl.DEFAULT_AUDIO_BUFFER_SIZE).toLong())

/** What the app may do without of the [maxMemory] it may take. */
private fun sparedFor(maxMemory: Long) = (maxMemory - APP_BYTES).coerceAtLeast(LEAST_BUFFER_BYTES)

/**
 * Media3 sizes what it keeps each time the tracks of a stream are chosen, which its builder cannot follow: [isLight] is asked there, one
 * player serving every stream while the level of the device may change.
 *
 * The size goes before the duration, as Media3 has it for a stream: a stream so heavy that it is full before [LIVE_START_MS], or before
 * what one that ran out waits for, plays on what is kept. The other way round, the size would hold nothing back.
 *
 * Media3 looks at the size between two segments only, and loads each whole: the next one is waited with until the app can do without the
 * memory it will take, told from what is kept already, but never until less than [LEAST_AHEAD_US] is left to play. Under that, more is
 * asked for even when the memory is full: with a sound that comes apart from its picture, what is ahead is that of the one that lags. The
 * picture may have taken all the room, which only playing gives back, and Media3 then asks for the one that lags alone.
 */
@OptIn(UnstableApi::class)
private class LiveLoadControl(maxMemory: Long, private val segmentUs: (Timeline) -> Long?, private val isLight: () -> Boolean) : DefaultLoadControl(
    DefaultAllocator(/* trimOnReset = */ true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    /* minBufferMs = */ DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
    /* minBufferForLocalPlaybackMs = */ DefaultLoadControl.DEFAULT_MIN_BUFFER_FOR_LOCAL_PLAYBACK_MS,
    /* maxBufferMs = */ DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
    /* maxBufferForLocalPlaybackMs = */ DefaultLoadControl.DEFAULT_MAX_BUFFER_FOR_LOCAL_PLAYBACK_MS,
    /* bufferForPlaybackMs = */ LIVE_START_MS,
    /* bufferForPlaybackForLocalPlaybackMs = */ DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_FOR_LOCAL_PLAYBACK_MS,
    /* bufferForPlaybackAfterRebufferMs = */ DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    /* bufferForPlaybackAfterRebufferForLocalPlaybackMs = */ DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_FOR_LOCAL_PLAYBACK_MS,
    DefaultLoadControl.DEFAULT_TARGET_BUFFER_BYTES,
    /* prioritizeTimeOverSizeThresholds = */ false,
    DefaultLoadControl.DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS_FOR_LOCAL_PLAYBACK,
    DefaultLoadControl.DEFAULT_BACK_BUFFER_DURATION_MS,
    DefaultLoadControl.DEFAULT_RETAIN_BACK_BUFFER_FROM_KEYFRAME,
) {
    private val spared = sparedFor(maxMemory)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        // Asked in every case: it remembers whether it was loading.
        val goesOn = super.shouldContinueLoading(parameters)
        val lasting = segmentUs(parameters.timeline) ?: return goesOn
        return parameters.bufferedDurationUs < LEAST_AHEAD_US || goesOn && hasRoomForTheNext(parameters, lasting)
    }

    /** The picture and the sound may come apart, each in a segment of its own at the same time: both are in what is kept. */
    private fun hasRoomForTheNext(parameters: LoadControl.Parameters, lasting: Long): Boolean {
        val kept = getAllocator(parameters.playerId).totalBytesAllocated.toLong()
        return kept + kept * lasting / parameters.bufferedDurationUs <= spared
    }

    override fun calculateTargetBufferBytes(parameters: LoadControl.Parameters, trackSelectionArray: Array<out ExoTrackSelection?>): Int {
        val usual = super.calculateTargetBufferBytes(parameters, trackSelectionArray)
        val most = if (isLight()) minOf(spared, LIGHT_BUFFER_BYTES) else spared
        return minOf(usual.toLong(), most).toInt()
    }
}

/** What a channel has loaded before it starts, in milliseconds. */
internal const val LIVE_START_MS = 500

/** What a light device keeps of a stream at most: 50 s of 10 Mbit/s. Media3 would keep twice as much, in the memory the app shares with it. */
private const val LIGHT_BUFFER_BYTES = 64 * 1024 * 1024L

/**
 * What the app keeps for itself of the memory Android gives it for its objects, where a stream is kept too: it was seen to hold 57 MiB of
 * it while a light movie plays.
 */
private const val APP_BYTES = 80 * 1024 * 1024L

/** What is kept of a stream at least, however little memory there is: 13 s of 10 Mbit/s. More would leave the app too little beside it. */
private const val LEAST_BUFFER_BYTES = 16 * 1024 * 1024L

/**
 * What is ahead when a segment is asked for whatever room is left, in microseconds. More than what one that ran out waits for, for it to
 * start again; and the time for the next one to begin to come, on a network that hesitates.
 */
private const val LEAST_AHEAD_US = 3_000_000L
