package io.github.zimbrel.qorvel.ui.settings

import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.gesture_help_about
import io.github.zimbrel.qorvel.resources.gesture_help_title
import io.github.zimbrel.qorvel.resources.groups_about
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.own_settings_about
import io.github.zimbrel.qorvel.resources.own_settings_title
import io.github.zimbrel.qorvel.resources.profiles_title
import io.github.zimbrel.qorvel.resources.reminders_title
import io.github.zimbrel.qorvel.resources.renames_about
import io.github.zimbrel.qorvel.resources.renames_title
import io.github.zimbrel.qorvel.resources.same_about
import io.github.zimbrel.qorvel.resources.same_title
import io.github.zimbrel.qorvel.resources.settings_app_language
import io.github.zimbrel.qorvel.resources.settings_app_language_about
import io.github.zimbrel.qorvel.resources.settings_audio
import io.github.zimbrel.qorvel.resources.settings_audio_about
import io.github.zimbrel.qorvel.resources.settings_channels_export_about
import io.github.zimbrel.qorvel.resources.settings_channels_file
import io.github.zimbrel.qorvel.resources.settings_clear_recent
import io.github.zimbrel.qorvel.resources.settings_clear_recent_about
import io.github.zimbrel.qorvel.resources.settings_colors
import io.github.zimbrel.qorvel.resources.settings_copy
import io.github.zimbrel.qorvel.resources.settings_copy_about
import io.github.zimbrel.qorvel.resources.settings_crash_export
import io.github.zimbrel.qorvel.resources.settings_crash_export_about
import io.github.zimbrel.qorvel.resources.settings_double_press
import io.github.zimbrel.qorvel.resources.settings_double_press_about
import io.github.zimbrel.qorvel.resources.settings_effects
import io.github.zimbrel.qorvel.resources.settings_effects_about
import io.github.zimbrel.qorvel.resources.settings_film_opening
import io.github.zimbrel.qorvel.resources.settings_film_opening_about
import io.github.zimbrel.qorvel.resources.settings_group_fixes
import io.github.zimbrel.qorvel.resources.settings_hidden_about
import io.github.zimbrel.qorvel.resources.settings_idle_stop
import io.github.zimbrel.qorvel.resources.settings_idle_stop_about
import io.github.zimbrel.qorvel.resources.settings_interface
import io.github.zimbrel.qorvel.resources.settings_margin
import io.github.zimbrel.qorvel.resources.settings_margin_about
import io.github.zimbrel.qorvel.resources.settings_no_guide
import io.github.zimbrel.qorvel.resources.settings_no_guide_about
import io.github.zimbrel.qorvel.resources.settings_numbers
import io.github.zimbrel.qorvel.resources.settings_numbers_about
import io.github.zimbrel.qorvel.resources.settings_palette_about
import io.github.zimbrel.qorvel.resources.settings_previews
import io.github.zimbrel.qorvel.resources.settings_previews_about
import io.github.zimbrel.qorvel.resources.settings_profiles_about
import io.github.zimbrel.qorvel.resources.settings_qualities
import io.github.zimbrel.qorvel.resources.settings_qualities_about
import io.github.zimbrel.qorvel.resources.settings_ranking
import io.github.zimbrel.qorvel.resources.settings_ranking_about
import io.github.zimbrel.qorvel.resources.settings_reminders_about
import io.github.zimbrel.qorvel.resources.settings_remote
import io.github.zimbrel.qorvel.resources.settings_remote_about
import io.github.zimbrel.qorvel.resources.settings_remote_export
import io.github.zimbrel.qorvel.resources.settings_remote_export_about
import io.github.zimbrel.qorvel.resources.settings_remote_import
import io.github.zimbrel.qorvel.resources.settings_remote_import_about
import io.github.zimbrel.qorvel.resources.settings_remote_reset
import io.github.zimbrel.qorvel.resources.settings_remote_reset_about
import io.github.zimbrel.qorvel.resources.settings_section_appearance
import io.github.zimbrel.qorvel.resources.settings_section_application
import io.github.zimbrel.qorvel.resources.settings_section_buttons
import io.github.zimbrel.qorvel.resources.settings_section_channels
import io.github.zimbrel.qorvel.resources.settings_section_organise
import io.github.zimbrel.qorvel.resources.settings_section_people
import io.github.zimbrel.qorvel.resources.settings_section_playback
import io.github.zimbrel.qorvel.resources.settings_short_names
import io.github.zimbrel.qorvel.resources.settings_short_names_about
import io.github.zimbrel.qorvel.resources.settings_small_window
import io.github.zimbrel.qorvel.resources.settings_small_window_about
import io.github.zimbrel.qorvel.resources.settings_start_screen
import io.github.zimbrel.qorvel.resources.settings_start_screen_about
import io.github.zimbrel.qorvel.resources.settings_subtitles
import io.github.zimbrel.qorvel.resources.settings_subtitles_about
import io.github.zimbrel.qorvel.resources.settings_update
import io.github.zimbrel.qorvel.resources.settings_update_about
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.settings_vault_about
import io.github.zimbrel.qorvel.resources.settings_which_interface_about
import io.github.zimbrel.qorvel.resources.settings_who
import io.github.zimbrel.qorvel.resources.settings_who_asked_about
import io.github.zimbrel.qorvel.resources.sources_about
import io.github.zimbrel.qorvel.resources.sources_title
import org.jetbrains.compose.resources.StringResource

/** Whom a setting holds for. */
enum class SettingScope { PROFILE, DEVICE }

/**
 * Every setting the app has, whatever the device: its [title], what it does, told while it is chosen, and its [scope]. A device shows those it has, where
 * [SettingsSection] puts them.
 *
 * Those that correct the channels, the same for every profile, are of the device: a child's profile gives its PIN for them.
 */
enum class Setting(val title: StringResource, val about: StringResource, val scope: SettingScope) {
    SUBTITLES(Res.string.settings_subtitles, Res.string.settings_subtitles_about, SettingScope.PROFILE),
    AUDIO(Res.string.settings_audio, Res.string.settings_audio_about, SettingScope.PROFILE),
    SMALL_WINDOW(Res.string.settings_small_window, Res.string.settings_small_window_about, SettingScope.DEVICE),
    IDLE_STOP(Res.string.settings_idle_stop, Res.string.settings_idle_stop_about, SettingScope.DEVICE),
    START_SCREEN(Res.string.settings_start_screen, Res.string.settings_start_screen_about, SettingScope.DEVICE),
    HIDDEN_ITEMS(Res.string.hidden_items_title, Res.string.settings_hidden_about, SettingScope.PROFILE),
    GROUPS(Res.string.settings_group_fixes, Res.string.groups_about, SettingScope.DEVICE),
    NO_GUIDE(Res.string.settings_no_guide, Res.string.settings_no_guide_about, SettingScope.DEVICE),
    RENAMES(Res.string.renames_title, Res.string.renames_about, SettingScope.DEVICE),
    SAME_CHANNELS(Res.string.same_title, Res.string.same_about, SettingScope.DEVICE),
    CLEAR_RECENT(Res.string.settings_clear_recent, Res.string.settings_clear_recent_about, SettingScope.PROFILE),
    NUMBERS(Res.string.settings_numbers, Res.string.settings_numbers_about, SettingScope.PROFILE),
    RANKING(Res.string.settings_ranking, Res.string.settings_ranking_about, SettingScope.PROFILE),
    QUALITIES(Res.string.settings_qualities, Res.string.settings_qualities_about, SettingScope.PROFILE),
    SHORT_NAMES(Res.string.settings_short_names, Res.string.settings_short_names_about, SettingScope.PROFILE),
    REMINDERS(Res.string.reminders_title, Res.string.settings_reminders_about, SettingScope.PROFILE),
    COLORS(Res.string.settings_colors, Res.string.settings_palette_about, SettingScope.PROFILE),
    LANGUAGE(Res.string.settings_app_language, Res.string.settings_app_language_about, SettingScope.PROFILE),
    INTERFACE(Res.string.settings_interface, Res.string.settings_which_interface_about, SettingScope.DEVICE),
    EFFECTS(Res.string.settings_effects, Res.string.settings_effects_about, SettingScope.DEVICE),
    MARGIN(Res.string.settings_margin, Res.string.settings_margin_about, SettingScope.DEVICE),
    GESTURE_HELP(Res.string.gesture_help_title, Res.string.gesture_help_about, SettingScope.DEVICE),
    BUTTONS(Res.string.settings_remote, Res.string.settings_remote_about, SettingScope.DEVICE),
    DOUBLE_PRESS(Res.string.settings_double_press, Res.string.settings_double_press_about, SettingScope.DEVICE),
    EXPORT_BUTTONS(Res.string.settings_remote_export, Res.string.settings_remote_export_about, SettingScope.DEVICE),
    IMPORT_BUTTONS(Res.string.settings_remote_import, Res.string.settings_remote_import_about, SettingScope.DEVICE),
    RESET_BUTTONS(Res.string.settings_remote_reset, Res.string.settings_remote_reset_about, SettingScope.DEVICE),
    PROFILES(Res.string.profiles_title, Res.string.settings_profiles_about, SettingScope.DEVICE),
    SOURCES(Res.string.sources_title, Res.string.sources_about, SettingScope.DEVICE),
    WHO_WATCHES(Res.string.settings_who, Res.string.settings_who_asked_about, SettingScope.DEVICE),

    /** Only where the app offers it. */
    VAULT(Res.string.settings_vault, Res.string.settings_vault_about, SettingScope.DEVICE),

    /** Only on a device that shares them. */
    OWN_SETTINGS(Res.string.own_settings_title, Res.string.own_settings_about, SettingScope.PROFILE),

    /** With the version installed: it is told nowhere else. */
    UPDATE(Res.string.settings_update, Res.string.settings_update_about, SettingScope.DEVICE),
    TEST_VERSIONS(Res.string.settings_previews, Res.string.settings_previews_about, SettingScope.DEVICE),
    EXPORT_CHANNELS(Res.string.settings_channels_file, Res.string.settings_channels_export_about, SettingScope.DEVICE),
    CRASH_REPORTS(Res.string.settings_crash_export, Res.string.settings_crash_export_about, SettingScope.DEVICE),
    FILM_OPENING(Res.string.settings_film_opening, Res.string.settings_film_opening_about, SettingScope.DEVICE),

    /** Only where a damaged database was kept apart; its text takes the date and the megabytes. */
    DAMAGED_COPY(Res.string.settings_copy, Res.string.settings_copy_about, SettingScope.DEVICE),
}

/**
 * The parts of the settings and what each holds, in the order they show in: the same on the TV, the phone, the tablet and the computer. One of which the
 * device has nothing does not show.
 *
 * No more than six settings in each: beyond, the lines would leave the screen of a TV.
 */
enum class SettingsSection(val title: StringResource, val settings: List<Setting>) {
    PLAYBACK(
        Res.string.settings_section_playback,
        listOf(Setting.SUBTITLES, Setting.AUDIO, Setting.SMALL_WINDOW, Setting.IDLE_STOP, Setting.START_SCREEN),
    ),
    ORGANISE(
        Res.string.settings_section_organise,
        listOf(Setting.HIDDEN_ITEMS, Setting.GROUPS, Setting.NO_GUIDE, Setting.RENAMES, Setting.SAME_CHANNELS, Setting.CLEAR_RECENT),
    ),
    CHANNELS(
        Res.string.settings_section_channels,
        listOf(Setting.NUMBERS, Setting.RANKING, Setting.QUALITIES, Setting.SHORT_NAMES, Setting.REMINDERS),
    ),
    APPEARANCE(
        Res.string.settings_section_appearance,
        listOf(Setting.COLORS, Setting.LANGUAGE, Setting.INTERFACE, Setting.EFFECTS, Setting.MARGIN),
    ),
    BUTTONS(
        Res.string.settings_section_buttons,
        listOf(Setting.GESTURE_HELP, Setting.BUTTONS, Setting.DOUBLE_PRESS, Setting.EXPORT_BUTTONS, Setting.IMPORT_BUTTONS, Setting.RESET_BUTTONS),
    ),
    PEOPLE(
        Res.string.settings_section_people,
        listOf(Setting.PROFILES, Setting.SOURCES, Setting.WHO_WATCHES, Setting.VAULT, Setting.OWN_SETTINGS),
    ),
    APPLICATION(
        Res.string.settings_section_application,
        listOf(Setting.UPDATE, Setting.TEST_VERSIONS, Setting.EXPORT_CHANNELS, Setting.CRASH_REPORTS, Setting.FILM_OPENING, Setting.DAMAGED_COPY),
    ),
    ;

    companion object {
        /** Where [setting] is. */
        fun of(setting: Setting): SettingsSection = entries.first { setting in it.settings }
    }
}
