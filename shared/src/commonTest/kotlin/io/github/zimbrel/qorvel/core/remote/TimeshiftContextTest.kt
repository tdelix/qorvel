package io.github.zimbrel.qorvel.core.remote

import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE_TIMESHIFT
import io.github.zimbrel.qorvel.core.remote.RemoteContext.VOD_PLAYER
import kotlin.test.Test
import kotlin.test.assertEquals

/** Time-shifted live: vod.player keys, except Back, which returns to live. */
class TimeshiftContextTest {

    private fun RemoteMapping.short(context: RemoteContext, key: Int) = actionFor(context, key, Gesture.SHORT)

    @Test
    fun theContextIsLiveTimeshiftAddedLast() {
        assertEquals("live.timeshift", LIVE_TIMESHIFT.id)
        assertEquals(LIVE_TIMESHIFT, RemoteContext.entries.last())
    }

    @Test
    fun itPlaysLikeVodPlayerButBackReturnsToLive() {
        val mapping = RemoteMapping()

        for (arrow in RemoteKeys.ARROWS) assertEquals(RemoteAction.SHOW_PLAYBACK_BAR, mapping.short(LIVE_TIMESHIFT, arrow))
        assertEquals(RemoteAction.SEEK_BACK, mapping.short(LIVE_TIMESHIFT, RemoteKeys.MEDIA_REWIND))
        assertEquals(RemoteAction.SEEK_FORWARD, mapping.short(LIVE_TIMESHIFT, RemoteKeys.MEDIA_FAST_FORWARD))
        assertEquals(RemoteAction.PLAY_PAUSE, mapping.short(LIVE_TIMESHIFT, RemoteKeys.DPAD_CENTER))
        assertEquals(RemoteAction.PLAY_PAUSE, mapping.short(LIVE_TIMESHIFT, RemoteKeys.MEDIA_PLAY_PAUSE))
        assertEquals(RemoteAction.BACK_TO_LIVE, mapping.short(LIVE_TIMESHIFT, RemoteKeys.BACK))
        assertEquals(RemoteAction.STOP, mapping.short(VOD_PLAYER, RemoteKeys.BACK))
    }

    @Test
    fun anOverrideInVodPlayerAppliesExceptOnBack() {
        val mapping = RemoteMapping(
            mapOf(
                KeyBinding(VOD_PLAYER, RemoteKeys.DPAD_RIGHT, Gesture.SHORT) to RemoteAction.MINI_GUIDE,
                KeyBinding(VOD_PLAYER, RemoteKeys.BACK, Gesture.SHORT) to RemoteAction.EXIT,
            ),
        )

        assertEquals(RemoteAction.MINI_GUIDE, mapping.short(LIVE_TIMESHIFT, RemoteKeys.DPAD_RIGHT))
        assertEquals(RemoteAction.BACK_TO_LIVE, mapping.short(LIVE_TIMESHIFT, RemoteKeys.BACK))
    }

    @Test
    fun anOverrideInLiveTimeshiftDoesNotReachVodPlayer() {
        val mapping = RemoteMapping(mapOf(KeyBinding(LIVE_TIMESHIFT, RemoteKeys.DPAD_RIGHT, Gesture.SHORT) to RemoteAction.MINI_GUIDE))

        assertEquals(RemoteAction.MINI_GUIDE, mapping.short(LIVE_TIMESHIFT, RemoteKeys.DPAD_RIGHT))
        assertEquals(RemoteAction.SHOW_PLAYBACK_BAR, mapping.short(VOD_PLAYER, RemoteKeys.DPAD_RIGHT))
    }

    @Test
    fun aFreeKeyTakesTheGlobalSetting() {
        val red = RemoteKeys.COLOURS.first()
        val mapping = RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.AUDIO_TRACK))

        assertEquals(RemoteAction.AUDIO_TRACK, mapping.short(LIVE_TIMESHIFT, red))
    }
}
