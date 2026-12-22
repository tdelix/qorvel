package io.github.zimbrel.qorvel.tv.settings

/** What became of a change of the settings. */
enum class SettingEnd {
    DONE,

    /** It holds for the whole device, and the profile in use is a child's: its PIN is to be given. */
    LOCKED,
    FAILED,
}
