package io.github.zimbrel.qorvel.core.remote

import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE_TIMESHIFT
import io.github.zimbrel.qorvel.core.remote.RemoteContext.VOD_PLAYER
import kotlin.test.Test
import kotlin.test.assertEquals

/** Time-shifted live: vod.player keys, except Back, which returns to live, and those a player has no use for, which are the live's. */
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

    /** They zap and open the other screens, as over the live: the next episode of a series means nothing there. */
    @Test
    fun theKeysAPlayerHasNoUseForAreThoseOfTheLive() {
        for (key in listOf(RemoteKeys.CHANNEL_UP, RemoteKeys.CHANNEL_DOWN, RemoteKeys.GUIDE, RemoteKeys.SEARCH)) {
            assertEquals(RemoteMapping().short(RemoteContext.LIVE, key), RemoteMapping().felt(LIVE_TIMESHIFT, key, Gesture.SHORT), "$key")
        }
        assertEquals(RemoteAction.NEXT_EPISODE, RemoteMapping().short(VOD_PLAYER, RemoteKeys.CHANNEL_UP))
    }

    /** Set for a replay first, then for a movie, then for the live, then for every screen; what moves in its bar is never the live's. */
    @Test
    fun theNearestSettingComesFirst() {
        val red = RemoteKeys.COLOURS.first()
        fun on(context: RemoteContext, key: Int = red) = KeyBinding(context, key, Gesture.SHORT)
        val live = RemoteMapping(mapOf(on(RemoteContext.LIVE) to RemoteAction.LAST_CHANNEL), mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.SEARCH))
        assertEquals(RemoteAction.LAST_CHANNEL, live.felt(LIVE_TIMESHIFT, red, Gesture.SHORT))
        val movie = live.with(on(VOD_PLAYER), RemoteAction.AUDIO_TRACK)
        assertEquals(RemoteAction.AUDIO_TRACK, movie.felt(LIVE_TIMESHIFT, red, Gesture.SHORT))
        assertEquals(RemoteAction.GUIDE, movie.with(on(LIVE_TIMESHIFT), RemoteAction.GUIDE).felt(LIVE_TIMESHIFT, red, Gesture.SHORT))
        assertEquals(RemoteAction.SEARCH, live.with(on(RemoteContext.LIVE), null).felt(LIVE_TIMESHIFT, red, Gesture.SHORT))
        for (key in RemoteKeys.ARROWS + RemoteKeys.DPAD_CENTER + RemoteKeys.DIGITS + RemoteKeys.MEDIA_PLAY_PAUSE) {
            val set = RemoteMapping(mapOf(on(RemoteContext.LIVE, key) to RemoteAction.GUIDE))
            assertEquals(RemoteMapping().short(LIVE_TIMESHIFT, key), set.short(LIVE_TIMESHIFT, key), "$key")
        }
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
