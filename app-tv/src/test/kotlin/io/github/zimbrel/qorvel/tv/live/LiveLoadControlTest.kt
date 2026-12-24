package io.github.zimbrel.qorvel.tv.live

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** When a live channel starts on what was loaded of it, and how much of it is loaded. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class LiveLoadControlTest {

    private val loadControl = liveLoadControl()

    @Test
    fun aChannelStartsAsSoonAsHalfASecondOfItIsLoaded() {
        assertEquals(500, LIVE_START_MS)
        assertFalse(loadControl.starts(loadedMs = LIVE_START_MS - 1))
        assertTrue(loadControl.starts(loadedMs = LIVE_START_MS))
    }

    /** Started again on as little, a stream that does not keep up would stop at every moment. */
    @Test
    fun aChannelThatRanOutWaitsForMore() {
        assertFalse(loadControl.starts(loadedMs = 1_999, rebuffering = true))
        assertTrue(loadControl.starts(loadedMs = 2_000, rebuffering = true))
    }

    /** Only the start is earlier: once it plays, as much as ever is kept ahead. */
    @Test
    fun asMuchAsEverIsLoadedAhead() {
        loadControl.onPrepared(PLAYER)
        assertTrue(loadControl.shouldContinueLoading(parameters(loadedMs = 49_999)))
        assertFalse(loadControl.shouldContinueLoading(parameters(loadedMs = 50_000)))
        assertFalse("not again before some of it played", loadControl.shouldContinueLoading(parameters(loadedMs = 50_000)))
    }

    /** 10 Mbit/s in segments of 10 s, where the app may take the least: a next one is waited with, and asked for well before the end. */
    @Test
    fun aUsualChannelInLongSegmentsNeverRunsLowWhereMemoryIsShort() {
        val asked = (1..10).filter { ahead -> inSegments(maxMemory = 96 * MIB, bytesPerSecond = 1_250_000, aheadSeconds = ahead) }
        assertEquals("the seconds ahead at which the next one is asked for", listOf(1, 2, 3), asked)
    }

    /** 25 Mbit/s: more than fits beside the next one, but not so little as to run out. */
    @Test
    fun aHeavyChannelInLongSegmentsKeepsSomethingAhead() {
        listOf(96 to listOf(1, 2), 128 to (1..6).toList(), 256 to (1..10).toList()).forEach { (memory, expected) ->
            val asked = (1..10).filter { ahead -> inSegments(memory * MIB, bytesPerSecond = 3_125_000, aheadSeconds = ahead) }
            assertEquals("$memory MiB", expected, asked)
        }
    }

    /** The picture took all the room, and the sound of the same seconds is still to come: without it, none of that room would come back. */
    @Test
    fun aSoundThatLagsIsAskedForWhateverThePictureTook() {
        fun asked(aheadMs: Int, segmentUs: Long?) = liveLoadControl(96 * MIB, segmentUs = { segmentUs }).run {
            open()
            load((30 * MIB).toInt())
            loadsMore(aheadMs)
        }
        assertTrue("none of the sound", asked(aheadMs = 0, segmentUs = 10_000_000L))
        assertTrue(asked(aheadMs = 2_999, segmentUs = 10_000_000L))
        assertFalse("enough of both", asked(aheadMs = 3_000, segmentUs = 10_000_000L))
        assertFalse("not in segments", asked(aheadMs = 0, segmentUs = null))
    }

    /** One segment of the picture and one of the sound are asked for together. */
    @Test
    fun roomIsLeftForTheSegmentOfThePictureAndForThatOfTheSound() {
        fun asked(vararg tracks: Long) = liveLoadControl(128 * MIB, segmentUs = { 10_000_000L }).run {
            open()
            tracks.forEach { load(it.toInt()) }
            loadsMore(10_000)
        }
        assertTrue("the picture alone", asked(22 * MIB))
        assertFalse("and the sound", asked(22 * MIB, 4 * MIB))
    }

    /** Whether the next segment of 10 s is asked for, [aheadSeconds] of the stream being kept. */
    private fun inSegments(maxMemory: Long, bytesPerSecond: Int, aheadSeconds: Int): Boolean =
        liveLoadControl(maxMemory, segmentUs = { 10_000_000L }).run {
            open()
            load(bytesPerSecond * aheadSeconds)
            loadsMore(aheadSeconds * 1_000)
        }

    private companion object {
        const val MIB = 1024 * 1024L
    }
}

/** Whether it lets a stream of a server start, or start again after it ran out, with [loadedMs] of it loaded. */
@OptIn(UnstableApi::class)
internal fun LoadControl.starts(loadedMs: Int, rebuffering: Boolean = false): Boolean {
    onPrepared(PLAYER)
    return shouldStartPlayback(parameters(loadedMs, rebuffering))
}

/** The stream before is closed, and one with a picture and a sound opens in the same player, none of it loaded. */
@OptIn(UnstableApi::class)
internal fun LoadControl.open() {
    onStopped(PLAYER)
    onPrepared(PLAYER)
    val picture = TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build())
    val sound = TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).build())
    val selected = arrayOf<ExoTrackSelection?>(FixedTrackSelection(picture, 0), FixedTrackSelection(sound, 0))
    onTracksSelected(parameters(loadedMs = 0), TrackGroupArray(picture, sound), selected)
}

/** [bytes] more of the stream that is open are kept in memory. */
@OptIn(UnstableApi::class)
internal fun LoadControl.load(bytes: Int) {
    val allocator = getAllocator(PLAYER)
    repeat(bytes / allocator.individualAllocationLength) { allocator.allocate() }
}

/** Whether more of the stream that is open is loaded, [loadedMs] of it being ahead. */
@OptIn(UnstableApi::class)
internal fun LoadControl.loadsMore(loadedMs: Int): Boolean = shouldContinueLoading(parameters(loadedMs))

/** [starts], for the stream that is open and what [load] kept of it. */
@OptIn(UnstableApi::class)
internal fun LoadControl.plays(loadedMs: Int, rebuffering: Boolean = false): Boolean = shouldStartPlayback(parameters(loadedMs, rebuffering))

@OptIn(UnstableApi::class)
private val PLAYER = PlayerId("live")

@OptIn(UnstableApi::class)
private fun parameters(loadedMs: Int, rebuffering: Boolean = false): LoadControl.Parameters {
    // The address tells a stream from a file of the device, which has thresholds of its own.
    val timeline = SinglePeriodTimeline(C.TIME_UNSET, false, true, true, null, MediaItem.fromUri("http://stream.invalid/live"))
    return LoadControl.Parameters(
        PLAYER, timeline, MediaPeriodId(timeline.getUidOfPeriod(0)), /* playbackPositionUs = */ 0, loadedMs * 1_000L,
        /* playbackSpeed = */ 1f, /* playWhenReady = */ true, rebuffering, /* targetLiveOffsetUs = */ C.TIME_UNSET, /* lastRebufferRealtimeMs = */ C.TIME_UNSET,
    )
}
