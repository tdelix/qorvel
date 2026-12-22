package io.github.zimbrel.qorvel.core.remote

/**
 * What a key does on a screen: the actions the user may bind, then those only the default table needs.
 * Exported by name with the mapping: never rename an entry once a version is out.
 */
enum class RemoteAction {
    // The actions the user may bind.
    NEXT_CHANNEL,
    PREVIOUS_CHANNEL,
    LAST_CHANNEL,
    GUIDE,
    MINI_GUIDE,
    CHANNEL_LIST,
    FAVORITES,
    ADD_TO_FAVORITES,
    NEXT_GROUP,
    PREVIOUS_GROUP,
    MULTIVIEW,
    PAUSE_LIVE,
    SEEK_BACK,
    SEEK_FORWARD,
    AUDIO_TRACK,
    SUBTITLES,
    ASPECT_RATIO,
    RECORD,
    SEARCH,
    PROGRAM_INFO,
    SWITCH_PROFILE,

    /** The current screen's menu: the channel menu in live views, tracks and speed in the player. */
    MENU,

    /** A digit starts or extends a channel number; the screen reads the digit from the key code. */
    NUMBER_ENTRY,

    /** Set by an override to silence a default; an unbound key resolves to null instead. */
    NONE,

    // Cells of the default table.
    /** Left to the screen's own handling: focus navigation, or a dialog's own keys. */
    NAVIGATE,
    INFO_BANNER,
    HIDE_OVERLAY_OR_CHANNEL_LIST,
    EXIT,

    /** One column to the left in the channel list (channels to groups). */
    COLUMN_LEFT,

    /** One column to the right in the channel list (groups to channels, channels to programmes). */
    COLUMN_RIGHT,
    PLAY_CHANNEL,

    /** From wherever the remote is in the list, which Back goes up one level at a time. */
    CLOSE_CHANNEL_LIST,
    PLAY_OR_PROGRAM_DETAILS,
    REMINDER_OR_RECORD,

    /** Gives what plays the whole screen, closing all that is over it: what a long Back does on every screen but live, whatever else is set. */
    BACK_TO_LIVE,

    SHOW_PLAYBACK_BAR,
    PLAY_PAUSE,
    NEXT_EPISODE,
    PREVIOUS_EPISODE,
    STOP,

    /** Digit n seeks to n × 10 % of the programme; the screen reads the digit from the key code. */
    SEEK_TO_PERCENT,

    /** Standard Back: goes up one level in the current screen, and leaves it from the top. */
    GO_BACK,

    /** Asks whether to leave the app: what a long Back does on live, whatever else is set. */
    QUIT,

    /** Lists the qualities of the line playing live; the banner in full where there is one quality alone, or a replay. */
    QUALITIES,
}
