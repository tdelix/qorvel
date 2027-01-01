package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.own_settings_about
import io.github.zimbrel.qorvel.resources.own_settings_keep
import io.github.zimbrel.qorvel.resources.own_settings_own
import io.github.zimbrel.qorvel.resources.own_settings_share
import io.github.zimbrel.qorvel.resources.own_settings_shared
import io.github.zimbrel.qorvel.resources.own_settings_title
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.organize.PanelLine
import io.github.zimbrel.qorvel.tv.organize.PanelLines
import io.github.zimbrel.qorvel.tv.organize.TALL_LINE_HEIGHT
import io.github.zimbrel.qorvel.tv.organize.spoken
import org.jetbrains.compose.resources.stringResource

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
