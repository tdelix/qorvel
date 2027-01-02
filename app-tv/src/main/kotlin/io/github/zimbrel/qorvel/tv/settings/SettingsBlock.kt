package io.github.zimbrel.qorvel.tv.settings

import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_block_channels
import io.github.zimbrel.qorvel.resources.settings_block_data
import io.github.zimbrel.qorvel.resources.settings_block_devices
import io.github.zimbrel.qorvel.resources.settings_block_display
import io.github.zimbrel.qorvel.resources.settings_block_exports
import io.github.zimbrel.qorvel.resources.settings_block_file
import io.github.zimbrel.qorvel.resources.settings_block_groups
import io.github.zimbrel.qorvel.resources.settings_block_languages
import io.github.zimbrel.qorvel.resources.settings_block_opening
import io.github.zimbrel.qorvel.resources.settings_block_profiles
import io.github.zimbrel.qorvel.resources.settings_block_programmes
import io.github.zimbrel.qorvel.resources.settings_block_recent
import io.github.zimbrel.qorvel.resources.settings_block_remote
import io.github.zimbrel.qorvel.resources.settings_block_screen
import io.github.zimbrel.qorvel.resources.settings_block_sources
import io.github.zimbrel.qorvel.resources.settings_block_stop_start
import io.github.zimbrel.qorvel.resources.settings_block_to_check
import io.github.zimbrel.qorvel.resources.settings_block_version
import io.github.zimbrel.qorvel.ui.settings.Setting
import org.jetbrains.compose.resources.StringResource

/** The settings of a section that go together in the panel, under a small [title]; a section keeps its order. */
internal enum class SettingsBlock(val title: StringResource, val settings: Set<Setting>) {
    LANGUAGES(Res.string.settings_block_languages, setOf(Setting.SUBTITLES, Setting.AUDIO)),
    STOP_START(Res.string.settings_block_stop_start, setOf(Setting.SMALL_WINDOW, Setting.IDLE_STOP, Setting.START_SCREEN)),
    GROUPS(Res.string.settings_block_groups, setOf(Setting.HIDDEN_ITEMS, Setting.GROUPS)),
    TO_CHECK(Res.string.settings_block_to_check, setOf(Setting.NO_GUIDE, Setting.RENAMES, Setting.SAME_CHANNELS)),
    RECENT(Res.string.settings_block_recent, setOf(Setting.CLEAR_RECENT)),
    CHANNELS(Res.string.settings_block_channels, setOf(Setting.NUMBERS, Setting.RANKING, Setting.QUALITIES, Setting.SHORT_NAMES)),
    PROGRAMMES(Res.string.settings_block_programmes, setOf(Setting.REMINDERS)),
    DISPLAY(Res.string.settings_block_display, setOf(Setting.COLORS, Setting.LANGUAGE, Setting.INTERFACE)),
    SCREEN(Res.string.settings_block_screen, setOf(Setting.EFFECTS, Setting.MARGIN)),
    REMOTE(Res.string.settings_block_remote, setOf(Setting.GESTURE_HELP, Setting.BUTTONS, Setting.DOUBLE_PRESS)),
    FILE(Res.string.settings_block_file, setOf(Setting.EXPORT_BUTTONS, Setting.IMPORT_BUTTONS)),
    PROFILES(Res.string.settings_block_profiles, setOf(Setting.PROFILES)),
    SOURCES(Res.string.settings_block_sources, setOf(Setting.SOURCES)),
    OPENING(Res.string.settings_block_opening, setOf(Setting.WHO_WATCHES)),
    DEVICES(Res.string.settings_block_devices, setOf(Setting.VAULT, Setting.OWN_SETTINGS)),
    VERSION(Res.string.settings_block_version, setOf(Setting.UPDATE, Setting.TEST_VERSIONS)),
    EXPORTS(Res.string.settings_block_exports, setOf(Setting.EXPORT_CHANNELS, Setting.CRASH_REPORTS, Setting.FILM_OPENING)),
    DATA(Res.string.settings_block_data, setOf(Setting.DAMAGED_COPY)),
}

/** The settings that [shown], those of a section in their order, go under. That of the original buttons stays with what is before it: there may be no file of them. */
internal fun blocksOf(shown: List<Setting>): List<Pair<SettingsBlock, List<Setting>>> {
    val blocks = mutableListOf<Pair<SettingsBlock, MutableList<Setting>>>()
    for (setting in shown) {
        val block = SettingsBlock.entries.firstOrNull { setting in it.settings } ?: blocks.lastOrNull()?.first ?: SettingsBlock.REMOTE
        if (blocks.lastOrNull()?.first != block) blocks += block to mutableListOf()
        blocks.last().second += setting
    }
    return blocks
}
