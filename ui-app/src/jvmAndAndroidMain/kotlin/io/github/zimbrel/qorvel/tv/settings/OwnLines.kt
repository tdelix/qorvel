package io.github.zimbrel.qorvel.tv.settings

import io.github.zimbrel.qorvel.core.overlay.ACCENT
import io.github.zimbrel.qorvel.core.overlay.AUDIO_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.BACKGROUND
import io.github.zimbrel.qorvel.core.overlay.GROUP_MODE
import io.github.zimbrel.qorvel.core.overlay.GROUP_VARIANTS
import io.github.zimbrel.qorvel.core.overlay.RANKING
import io.github.zimbrel.qorvel.core.overlay.SHOW_NUMBERS
import io.github.zimbrel.qorvel.core.overlay.SIMPLE_NAMES
import io.github.zimbrel.qorvel.core.overlay.SUBTITLE_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.UI_LANGUAGE
import io.github.zimbrel.qorvel.ui.settings.Setting
import org.jetbrains.compose.resources.StringResource

/** What the settings call [setting], kept under [keys]; [isOwn] when this device keeps a value of its own of one of them. */
class OwnLine(val setting: Setting, val keys: Set<String>, val isOwn: Boolean) {
    val title: StringResource get() = setting.title
}

/** In the order of the settings: what one entry sets goes together. */
val OWN_LINES: Map<Setting, Set<String>> = linkedMapOf(
    Setting.AUDIO to setOf(AUDIO_LANGUAGES),
    Setting.SUBTITLES to setOf(SUBTITLE_LANGUAGES),
    Setting.GROUPS to setOf(GROUP_MODE),
    Setting.RANKING to setOf(RANKING),
    Setting.QUALITIES to setOf(GROUP_VARIANTS),
    Setting.SHORT_NAMES to setOf(SIMPLE_NAMES),
    Setting.NUMBERS to setOf(SHOW_NUMBERS),
    Setting.LANGUAGE to setOf(UI_LANGUAGE),
    Setting.COLORS to setOf(ACCENT, BACKGROUND),
)

/** [areOwn] says of each key whether the device keeps its own value. */
fun ownLines(areOwn: Map<String, Boolean>): List<OwnLine> = OWN_LINES.map { (setting, keys) -> OwnLine(setting, keys, keys.any { areOwn[it] == true }) }
