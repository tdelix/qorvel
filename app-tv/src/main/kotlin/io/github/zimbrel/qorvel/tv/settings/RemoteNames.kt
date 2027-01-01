package io.github.zimbrel.qorvel.tv.settings

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_replay_back
import io.github.zimbrel.qorvel.resources.live_replay_forward
import io.github.zimbrel.qorvel.resources.remote_browse
import io.github.zimbrel.qorvel.resources.remote_do_add_to_favorites
import io.github.zimbrel.qorvel.resources.remote_do_add_to_favorites_short
import io.github.zimbrel.qorvel.resources.remote_do_aspect_ratio
import io.github.zimbrel.qorvel.resources.remote_do_aspect_ratio_short
import io.github.zimbrel.qorvel.resources.remote_do_audio_track
import io.github.zimbrel.qorvel.resources.remote_do_back_to_live
import io.github.zimbrel.qorvel.resources.remote_do_back_to_live_or_quit
import io.github.zimbrel.qorvel.resources.remote_do_back_to_live_or_quit_short
import io.github.zimbrel.qorvel.resources.remote_do_channel_list
import io.github.zimbrel.qorvel.resources.remote_do_close_list
import io.github.zimbrel.qorvel.resources.remote_do_column_left
import io.github.zimbrel.qorvel.resources.remote_do_column_left_short
import io.github.zimbrel.qorvel.resources.remote_do_column_right
import io.github.zimbrel.qorvel.resources.remote_do_column_right_short
import io.github.zimbrel.qorvel.resources.remote_do_exit
import io.github.zimbrel.qorvel.resources.remote_do_favorites
import io.github.zimbrel.qorvel.resources.remote_do_go_back
import io.github.zimbrel.qorvel.resources.remote_do_guide
import io.github.zimbrel.qorvel.resources.remote_do_hide_or_list
import io.github.zimbrel.qorvel.resources.remote_do_hide_or_list_short
import io.github.zimbrel.qorvel.resources.remote_do_info_banner
import io.github.zimbrel.qorvel.resources.remote_do_info_banner_short
import io.github.zimbrel.qorvel.resources.remote_do_last_channel
import io.github.zimbrel.qorvel.resources.remote_do_menu
import io.github.zimbrel.qorvel.resources.remote_do_multiview
import io.github.zimbrel.qorvel.resources.remote_do_navigate
import io.github.zimbrel.qorvel.resources.remote_do_next_channel
import io.github.zimbrel.qorvel.resources.remote_do_next_episode
import io.github.zimbrel.qorvel.resources.remote_do_next_episode_short
import io.github.zimbrel.qorvel.resources.remote_do_next_group
import io.github.zimbrel.qorvel.resources.remote_do_none
import io.github.zimbrel.qorvel.resources.remote_do_number_entry
import io.github.zimbrel.qorvel.resources.remote_do_number_entry_short
import io.github.zimbrel.qorvel.resources.remote_do_pause_live
import io.github.zimbrel.qorvel.resources.remote_do_play_channel
import io.github.zimbrel.qorvel.resources.remote_do_play_pause
import io.github.zimbrel.qorvel.resources.remote_do_play_pause_short
import io.github.zimbrel.qorvel.resources.remote_do_playback_bar
import io.github.zimbrel.qorvel.resources.remote_do_playback_bar_short
import io.github.zimbrel.qorvel.resources.remote_do_previous_channel
import io.github.zimbrel.qorvel.resources.remote_do_previous_channel_short
import io.github.zimbrel.qorvel.resources.remote_do_previous_episode
import io.github.zimbrel.qorvel.resources.remote_do_previous_episode_short
import io.github.zimbrel.qorvel.resources.remote_do_previous_group
import io.github.zimbrel.qorvel.resources.remote_do_previous_group_short
import io.github.zimbrel.qorvel.resources.remote_do_program_info
import io.github.zimbrel.qorvel.resources.remote_do_program_info_short
import io.github.zimbrel.qorvel.resources.remote_do_qualities
import io.github.zimbrel.qorvel.resources.remote_do_quit
import io.github.zimbrel.qorvel.resources.remote_do_record
import io.github.zimbrel.qorvel.resources.remote_do_reminder_or_record
import io.github.zimbrel.qorvel.resources.remote_do_search
import io.github.zimbrel.qorvel.resources.remote_do_seek_back
import io.github.zimbrel.qorvel.resources.remote_do_seek_forward
import io.github.zimbrel.qorvel.resources.remote_do_seek_to_percent
import io.github.zimbrel.qorvel.resources.remote_do_seek_to_percent_short
import io.github.zimbrel.qorvel.resources.remote_do_stop
import io.github.zimbrel.qorvel.resources.remote_do_subtitles
import io.github.zimbrel.qorvel.resources.remote_do_switch_profile
import io.github.zimbrel.qorvel.resources.remote_do_switch_profile_short
import io.github.zimbrel.qorvel.resources.remote_do_watch
import io.github.zimbrel.qorvel.resources.remote_everywhere
import io.github.zimbrel.qorvel.resources.remote_guide
import io.github.zimbrel.qorvel.resources.remote_live
import io.github.zimbrel.qorvel.resources.remote_live_channels
import io.github.zimbrel.qorvel.resources.remote_live_overlay
import io.github.zimbrel.qorvel.resources.remote_live_timeshift
import io.github.zimbrel.qorvel.resources.remote_multiview
import io.github.zimbrel.qorvel.resources.remote_settings
import io.github.zimbrel.qorvel.resources.remote_vod_browse
import io.github.zimbrel.qorvel.resources.remote_vod_player
import io.github.zimbrel.qorvel.resources.settings_remote_double
import io.github.zimbrel.qorvel.resources.settings_remote_key_back
import io.github.zimbrel.qorvel.resources.settings_remote_key_blue
import io.github.zimbrel.qorvel.resources.settings_remote_key_channel_down
import io.github.zimbrel.qorvel.resources.settings_remote_key_channel_up
import io.github.zimbrel.qorvel.resources.settings_remote_key_down
import io.github.zimbrel.qorvel.resources.settings_remote_key_forward
import io.github.zimbrel.qorvel.resources.settings_remote_key_green
import io.github.zimbrel.qorvel.resources.settings_remote_key_guide
import io.github.zimbrel.qorvel.resources.settings_remote_key_info
import io.github.zimbrel.qorvel.resources.settings_remote_key_last
import io.github.zimbrel.qorvel.resources.settings_remote_key_left
import io.github.zimbrel.qorvel.resources.settings_remote_key_menu
import io.github.zimbrel.qorvel.resources.settings_remote_key_ok
import io.github.zimbrel.qorvel.resources.settings_remote_key_other
import io.github.zimbrel.qorvel.resources.settings_remote_key_pause
import io.github.zimbrel.qorvel.resources.settings_remote_key_play
import io.github.zimbrel.qorvel.resources.settings_remote_key_play_pause
import io.github.zimbrel.qorvel.resources.settings_remote_key_record
import io.github.zimbrel.qorvel.resources.settings_remote_key_red
import io.github.zimbrel.qorvel.resources.settings_remote_key_rewind
import io.github.zimbrel.qorvel.resources.settings_remote_key_right
import io.github.zimbrel.qorvel.resources.settings_remote_key_search
import io.github.zimbrel.qorvel.resources.settings_remote_key_stop
import io.github.zimbrel.qorvel.resources.settings_remote_key_subtitles
import io.github.zimbrel.qorvel.resources.settings_remote_key_up
import io.github.zimbrel.qorvel.resources.settings_remote_key_yellow
import io.github.zimbrel.qorvel.resources.settings_remote_long
import io.github.zimbrel.qorvel.resources.settings_remote_short
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The name of a key as it is printed on most remotes; its code where it has none. */
@Composable
internal fun keyName(keyCode: Int): String = when (keyCode) {
    in RemoteKeys.DIGITS -> (keyCode - RemoteKeys.DIGITS.first()).toString()
    else -> KEY_NAMES[keyCode]?.let { stringResource(it) } ?: stringResource(Res.string.settings_remote_key_other, keyCode)
}

private val KEY_NAMES: Map<Int, StringResource> = mapOf(
    RemoteKeys.DPAD_UP to Res.string.settings_remote_key_up,
    RemoteKeys.DPAD_DOWN to Res.string.settings_remote_key_down,
    RemoteKeys.DPAD_LEFT to Res.string.settings_remote_key_left,
    RemoteKeys.DPAD_RIGHT to Res.string.settings_remote_key_right,
    RemoteKeys.DPAD_CENTER to Res.string.settings_remote_key_ok,
    RemoteKeys.BACK to Res.string.settings_remote_key_back,
    RemoteKeys.CHANNEL_UP to Res.string.settings_remote_key_channel_up,
    RemoteKeys.CHANNEL_DOWN to Res.string.settings_remote_key_channel_down,
    RemoteKeys.GUIDE to Res.string.settings_remote_key_guide,
    RemoteKeys.SEARCH to Res.string.settings_remote_key_search,
    RemoteKeys.MEDIA_PLAY_PAUSE to Res.string.settings_remote_key_play_pause,
    RemoteKeys.MEDIA_REWIND to Res.string.settings_remote_key_rewind,
    RemoteKeys.MEDIA_FAST_FORWARD to Res.string.settings_remote_key_forward,
    RemoteKeys.MENU to Res.string.settings_remote_key_menu,
    KeyEvent.KEYCODE_PROG_RED to Res.string.settings_remote_key_red,
    KeyEvent.KEYCODE_PROG_GREEN to Res.string.settings_remote_key_green,
    KeyEvent.KEYCODE_PROG_YELLOW to Res.string.settings_remote_key_yellow,
    KeyEvent.KEYCODE_PROG_BLUE to Res.string.settings_remote_key_blue,
    KeyEvent.KEYCODE_INFO to Res.string.settings_remote_key_info,
    KeyEvent.KEYCODE_MEDIA_RECORD to Res.string.settings_remote_key_record,
    KeyEvent.KEYCODE_MEDIA_STOP to Res.string.settings_remote_key_stop,
    KeyEvent.KEYCODE_MEDIA_PLAY to Res.string.settings_remote_key_play,
    KeyEvent.KEYCODE_MEDIA_PAUSE to Res.string.settings_remote_key_pause,
    KeyEvent.KEYCODE_CAPTIONS to Res.string.settings_remote_key_subtitles,
    KeyEvent.KEYCODE_LAST_CHANNEL to Res.string.settings_remote_key_last,
)

internal val Gesture.title: StringResource
    get() = when (this) {
        Gesture.SHORT -> Res.string.settings_remote_short
        Gesture.LONG -> Res.string.settings_remote_long
        Gesture.DOUBLE -> Res.string.settings_remote_double
    }

/** Every screen without one. */
internal val RemoteContext?.title: StringResource
    get() = when (this) {
        null -> Res.string.remote_everywhere
        RemoteContext.LIVE -> Res.string.remote_live
        RemoteContext.LIVE_OVERLAY -> Res.string.remote_live_overlay
        RemoteContext.LIVE_CHANNELS -> Res.string.remote_live_channels
        RemoteContext.GUIDE -> Res.string.remote_guide
        RemoteContext.BROWSE -> Res.string.remote_browse
        RemoteContext.VOD_BROWSE -> Res.string.remote_vod_browse
        RemoteContext.VOD_PLAYER -> Res.string.remote_vod_player
        RemoteContext.MULTIVIEW -> Res.string.remote_multiview
        RemoteContext.SETTINGS -> Res.string.remote_settings
        RemoteContext.LIVE_TIMESHIFT -> Res.string.remote_live_timeshift
    }

internal val RemoteAction.title: StringResource
    get() = when (this) {
        // There is no smaller guide: both open the same one.
        RemoteAction.NEXT_CHANNEL -> Res.string.remote_do_next_channel
        RemoteAction.PREVIOUS_CHANNEL -> Res.string.remote_do_previous_channel
        RemoteAction.LAST_CHANNEL -> Res.string.remote_do_last_channel
        RemoteAction.GUIDE, RemoteAction.MINI_GUIDE -> Res.string.remote_do_guide
        RemoteAction.CHANNEL_LIST -> Res.string.remote_do_channel_list
        RemoteAction.FAVORITES -> Res.string.remote_do_favorites
        RemoteAction.ADD_TO_FAVORITES -> Res.string.remote_do_add_to_favorites
        RemoteAction.NEXT_GROUP -> Res.string.remote_do_next_group
        RemoteAction.PREVIOUS_GROUP -> Res.string.remote_do_previous_group
        RemoteAction.MULTIVIEW -> Res.string.remote_do_multiview
        RemoteAction.PAUSE_LIVE -> Res.string.remote_do_pause_live
        RemoteAction.SEEK_BACK -> Res.string.remote_do_seek_back
        RemoteAction.SEEK_FORWARD -> Res.string.remote_do_seek_forward
        RemoteAction.AUDIO_TRACK -> Res.string.remote_do_audio_track
        RemoteAction.SUBTITLES -> Res.string.remote_do_subtitles
        RemoteAction.ASPECT_RATIO -> Res.string.remote_do_aspect_ratio
        RemoteAction.RECORD -> Res.string.remote_do_record
        RemoteAction.SEARCH -> Res.string.remote_do_search
        RemoteAction.PROGRAM_INFO -> Res.string.remote_do_program_info
        RemoteAction.SWITCH_PROFILE -> Res.string.remote_do_switch_profile
        RemoteAction.MENU -> Res.string.remote_do_menu
        RemoteAction.NUMBER_ENTRY -> Res.string.remote_do_number_entry
        RemoteAction.NONE -> Res.string.remote_do_none
        RemoteAction.NAVIGATE -> Res.string.remote_do_navigate
        RemoteAction.INFO_BANNER -> Res.string.remote_do_info_banner
        RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST -> Res.string.remote_do_hide_or_list
        RemoteAction.EXIT -> Res.string.remote_do_exit
        RemoteAction.COLUMN_LEFT -> Res.string.remote_do_column_left
        RemoteAction.COLUMN_RIGHT -> Res.string.remote_do_column_right
        RemoteAction.PLAY_CHANNEL -> Res.string.remote_do_play_channel
        RemoteAction.CLOSE_CHANNEL_LIST -> Res.string.remote_do_close_list
        // The sheet of the programme is another press away.
        RemoteAction.PLAY_OR_PROGRAM_DETAILS -> Res.string.remote_do_watch
        RemoteAction.REMINDER_OR_RECORD -> Res.string.remote_do_reminder_or_record
        RemoteAction.BACK_TO_LIVE -> Res.string.remote_do_back_to_live
        RemoteAction.SHOW_PLAYBACK_BAR -> Res.string.remote_do_playback_bar
        RemoteAction.PLAY_PAUSE -> Res.string.remote_do_play_pause
        RemoteAction.NEXT_EPISODE -> Res.string.remote_do_next_episode
        RemoteAction.PREVIOUS_EPISODE -> Res.string.remote_do_previous_episode
        RemoteAction.STOP -> Res.string.remote_do_stop
        RemoteAction.SEEK_TO_PERCENT -> Res.string.remote_do_seek_to_percent
        RemoteAction.GO_BACK -> Res.string.remote_do_go_back
        RemoteAction.QUIT -> Res.string.remote_do_quit
        RemoteAction.QUALITIES -> Res.string.remote_do_qualities
    }

/** [title], in the words of [context] where it does not do it as the others: a replay goes by minutes. */
internal fun RemoteAction.titleOn(context: RemoteContext?): StringResource = when {
    context == RemoteContext.LIVE_TIMESHIFT && this == RemoteAction.SEEK_BACK -> Res.string.live_replay_back
    context == RemoteContext.LIVE_TIMESHIFT && this == RemoteAction.SEEK_FORWARD -> Res.string.live_replay_forward
    else -> title
}

/** A shorter name for those that a cell of the table would cut. */
internal val StringResource.inACell: StringResource
    get() = when (this) {
        Res.string.remote_do_hide_or_list -> Res.string.remote_do_hide_or_list_short
        Res.string.remote_do_back_to_live_or_quit -> Res.string.remote_do_back_to_live_or_quit_short
        Res.string.remote_do_add_to_favorites -> Res.string.remote_do_add_to_favorites_short
        Res.string.remote_do_play_pause -> Res.string.remote_do_play_pause_short
        Res.string.remote_do_seek_to_percent -> Res.string.remote_do_seek_to_percent_short
        Res.string.remote_do_previous_channel -> Res.string.remote_do_previous_channel_short
        Res.string.remote_do_previous_group -> Res.string.remote_do_previous_group_short
        Res.string.remote_do_previous_episode -> Res.string.remote_do_previous_episode_short
        Res.string.remote_do_next_episode -> Res.string.remote_do_next_episode_short
        Res.string.remote_do_aspect_ratio -> Res.string.remote_do_aspect_ratio_short
        Res.string.remote_do_program_info -> Res.string.remote_do_program_info_short
        Res.string.remote_do_switch_profile -> Res.string.remote_do_switch_profile_short
        Res.string.remote_do_number_entry -> Res.string.remote_do_number_entry_short
        Res.string.remote_do_info_banner -> Res.string.remote_do_info_banner_short
        Res.string.remote_do_column_left -> Res.string.remote_do_column_left_short
        Res.string.remote_do_column_right -> Res.string.remote_do_column_right_short
        Res.string.remote_do_playback_bar -> Res.string.remote_do_playback_bar_short
        else -> this
    }
