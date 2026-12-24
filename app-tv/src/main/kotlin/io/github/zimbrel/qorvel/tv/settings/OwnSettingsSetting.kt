package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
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
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.groups_title
import io.github.zimbrel.qorvel.resources.own_settings_about
import io.github.zimbrel.qorvel.resources.own_settings_keep
import io.github.zimbrel.qorvel.resources.own_settings_own
import io.github.zimbrel.qorvel.resources.own_settings_share
import io.github.zimbrel.qorvel.resources.own_settings_shared
import io.github.zimbrel.qorvel.resources.own_settings_title
import io.github.zimbrel.qorvel.resources.settings_audio
import io.github.zimbrel.qorvel.resources.settings_colors
import io.github.zimbrel.qorvel.resources.settings_group_variants
import io.github.zimbrel.qorvel.resources.settings_language
import io.github.zimbrel.qorvel.resources.settings_numbers
import io.github.zimbrel.qorvel.resources.settings_ranking
import io.github.zimbrel.qorvel.resources.settings_shown_names
import io.github.zimbrel.qorvel.resources.settings_subtitles
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.organize.PanelLine
import io.github.zimbrel.qorvel.tv.organize.PanelLines
import io.github.zimbrel.qorvel.tv.organize.TALL_LINE_HEIGHT
import io.github.zimbrel.qorvel.tv.organize.spoken
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the settings call [title], kept under [keys]; [isOwn] when this device keeps a value of its own of one of them. */
internal class OwnLine(val title: StringResource, val keys: Set<String>, val isOwn: Boolean)

/** In the order of the settings, under their names there: what one entry sets goes together. */
internal val OWN_LINES: Map<StringResource, Set<String>> = linkedMapOf(
    Res.string.settings_audio to setOf(AUDIO_LANGUAGES),
    Res.string.settings_subtitles to setOf(SUBTITLE_LANGUAGES),
    Res.string.groups_title to setOf(GROUP_MODE),
    Res.string.settings_ranking to setOf(RANKING),
    Res.string.settings_group_variants to setOf(GROUP_VARIANTS),
    Res.string.settings_shown_names to setOf(SIMPLE_NAMES),
    Res.string.settings_numbers to setOf(SHOW_NUMBERS),
    Res.string.settings_language to setOf(UI_LANGUAGE),
    Res.string.settings_colors to setOf(ACCENT, BACKGROUND),
)

/** [areOwn] says of each key whether the device keeps its own value. */
internal fun ownLines(areOwn: Map<String, Boolean>): List<OwnLine> = OWN_LINES.map { (title, keys) -> OwnLine(title, keys, keys.any { areOwn[it] == true }) }

/** The settings that the devices share, over the others: OK on one keeps it for this device, or takes again what the others have. */
@Composable
internal fun OwnSettingsSetting(
    lines: List<OwnLine>,
    onChange: (OwnLine) -> Unit,
    level: RenderLevel,
    heightScale: Float,
    notice: ListNotice,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val about = stringResource(Res.string.own_settings_about)
    val texts = lines.map {
        PanelLine(
            aside = "", stringResource(it.title), stringResource(if (it.isOwn) Res.string.own_settings_own else Res.string.own_settings_shared),
            stringResource(if (it.isOwn) Res.string.own_settings_share else Res.string.own_settings_keep),
        )
    }
    SettingPanel(lines, id = { it.title }, notice, onOk = onChange, onClose, spoken = { texts.getOrNull(it)?.spoken() ?: about }) {
        PanelLines(
            stringResource(Res.string.own_settings_title), texts.size, { index -> texts.getOrNull(index) }, about, it, level, heightScale, asideWidth = 0.dp,
            modifier.width(440.dp).testTag(OWN_SETTINGS_TAG), TALL_LINE_HEIGHT,
        )
    }
}

internal const val OWN_SETTINGS_TAG = "own-settings"
