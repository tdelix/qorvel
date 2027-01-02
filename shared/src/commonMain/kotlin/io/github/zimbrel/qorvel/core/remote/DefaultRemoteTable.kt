package io.github.zimbrel.qorvel.core.remote

import io.github.zimbrel.qorvel.core.remote.RemoteAction.*

/**
 * The default key table: four columns (live, its channel list, the guide, the player), then the few defaults the
 * inheritance and the navigation guard need. Children hold no copy of their parent's defaults.
 */
object DefaultRemoteTable {

    /** Where the live has the whole screen already. */
    private val PICTURE = setOf(RemoteContext.LIVE, RemoteContext.MULTIVIEW)

    val bindings: Map<KeyBinding, RemoteAction> = buildMap {
        // A repeated cell would silently replace a default: fail at load instead.
        fun bind(context: RemoteContext, key: Int, gesture: Gesture, action: RemoteAction) {
            val binding = KeyBinding(context, key, gesture)
            check(put(binding, action) == null) { "duplicate default for $binding" }
        }

        // One row of the table: live, live.channels, guide, vod.player; null is a free cell.
        fun row(key: Int, gesture: Gesture, live: RemoteAction?, channels: RemoteAction?, guide: RemoteAction?, player: RemoteAction?) {
            listOf(
                RemoteContext.LIVE to live,
                RemoteContext.LIVE_CHANNELS to channels,
                RemoteContext.GUIDE to guide,
                RemoteContext.VOD_PLAYER to player,
            ).forEach { (context, action) ->
                if (action != null) bind(context, key, gesture, action)
            }
        }
        row(RemoteKeys.DPAD_UP, Gesture.SHORT, PREVIOUS_CHANNEL, NAVIGATE, NAVIGATE, SHOW_PLAYBACK_BAR)
        row(RemoteKeys.DPAD_DOWN, Gesture.SHORT, NEXT_CHANNEL, NAVIGATE, NAVIGATE, SHOW_PLAYBACK_BAR)
        // The arrows are those of the bar of the player: they move in the movie on its line alone.
        row(RemoteKeys.DPAD_LEFT, Gesture.SHORT, CHANNEL_LIST, COLUMN_LEFT, NAVIGATE, SHOW_PLAYBACK_BAR)
        row(RemoteKeys.DPAD_RIGHT, Gesture.SHORT, MINI_GUIDE, COLUMN_RIGHT, NAVIGATE, SHOW_PLAYBACK_BAR)
        row(RemoteKeys.DPAD_CENTER, Gesture.SHORT, INFO_BANNER, PLAY_CHANNEL, PLAY_OR_PROGRAM_DETAILS, PLAY_PAUSE)
        row(RemoteKeys.DPAD_CENTER, Gesture.LONG, QUALITIES, MENU, PROGRAM_INFO, MENU)
        row(RemoteKeys.CHANNEL_UP, Gesture.SHORT, NEXT_CHANNEL, NEXT_GROUP, NEXT_GROUP, NEXT_EPISODE)
        row(RemoteKeys.CHANNEL_DOWN, Gesture.SHORT, PREVIOUS_CHANNEL, PREVIOUS_GROUP, PREVIOUS_GROUP, PREVIOUS_EPISODE)
        row(RemoteKeys.GUIDE, Gesture.SHORT, GUIDE, GUIDE, null, null)
        row(RemoteKeys.SEARCH, Gesture.SHORT, SEARCH, SEARCH, SEARCH, null)
        row(RemoteKeys.MEDIA_PLAY_PAUSE, Gesture.SHORT, PAUSE_LIVE, null, null, PLAY_PAUSE)
        // The keys that only play or only pause do that alone: the player reads which from the key code.
        row(RemoteKeys.MEDIA_PLAY, Gesture.SHORT, null, null, null, PLAY_PAUSE)
        row(RemoteKeys.MEDIA_PAUSE, Gesture.SHORT, null, null, null, PLAY_PAUSE)
        row(RemoteKeys.MEDIA_STOP, Gesture.SHORT, null, null, null, STOP)
        row(RemoteKeys.MEDIA_REWIND, Gesture.SHORT, null, null, null, SEEK_BACK)
        row(RemoteKeys.MEDIA_FAST_FORWARD, Gesture.SHORT, null, null, null, SEEK_FORWARD)
        RemoteKeys.DIGITS.forEach { row(it, Gesture.SHORT, NUMBER_ENTRY, NUMBER_ENTRY, NUMBER_ENTRY, SEEK_TO_PERCENT) }
        row(RemoteKeys.BACK, Gesture.SHORT, HIDE_OVERLAY_OR_CHANNEL_LIST, GO_BACK, GO_BACK, STOP)
        row(RemoteKeys.BACK, Gesture.DOUBLE, EXIT, null, null, null)

        // Time-shifted live, a replay, inherits vod.player; only its Back differs here: it has the whole screen in the place of the live, whose other keys it keeps (RemoteMapping).
        bind(RemoteContext.LIVE_TIMESHIFT, RemoteKeys.BACK, Gesture.SHORT, BACK_TO_LIVE)
        bind(RemoteContext.LIVE_TIMESHIFT, RemoteKeys.BACK, Gesture.LONG, QUIT)
        // Standard navigation of the guarded screens; vod.browse inherits browse.
        for (context in listOf(RemoteContext.BROWSE, RemoteContext.SETTINGS)) {
            for (key in RemoteKeys.ARROWS + RemoteKeys.DPAD_CENTER) {
                bind(context, key, Gesture.SHORT, NAVIGATE)
            }
            bind(context, RemoteKeys.BACK, Gesture.SHORT, GO_BACK)
        }
        // Long OK opens the item's menu in lists.
        bind(RemoteContext.BROWSE, RemoteKeys.DPAD_CENTER, Gesture.LONG, MENU)
        // A long Back gives the live the whole screen wherever the remote is, and asks from there whether to leave the app; children inherit it.
        for (context in RemoteContext.entries.filter { it.parent == null }) {
            bind(context, RemoteKeys.BACK, Gesture.LONG, if (context in PICTURE) QUIT else BACK_TO_LIVE)
        }
    }
}
