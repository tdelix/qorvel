package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.ui.settings.SettingsSection

/**
 * What the setting under the remote does, and whom it is for: under the picture of what plays, at the height of the lines without one. It is only seen: what
 * reads the screen says it with the line.
 */
@Composable
internal fun SettingAbout(title: String, about: String, scope: String, inset: LiveInset?, modifier: Modifier) = Column(
    modifier
        .padding(top = inset?.let { it.bottom + 16.dp } ?: LINES_TOP, end = GUIDE_INSET.end, bottom = 34.dp)
        .width(GUIDE_INSET.width).padding(horizontal = 6.dp).semantics { hideFromAccessibility() }.testTag(SETTING_ABOUT_TAG),
    Arrangement.spacedBy(6.dp),
) {
    Text(title, color = CadranColors.Text, style = cadranTitle(14.sp))
    Text(about, color = CadranColors.TagText, style = cadranText(13.sp))
    Text(scope, color = CadranColors.TextSecondary, style = cadranText(12.sp))
}

/** From either end of [sections], [on] being the one under the remote, the arrow that leads out goes to the other: not under a key held down, as in the main menu. */
internal fun Modifier.goingRound(on: SettingsSection, sections: List<SettingsSection>, onOther: (SettingsSection) -> Unit): Modifier = onPreviewKeyEvent { event ->
    val other = when {
        event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount > 0 -> null
        event.key == Key.DirectionUp && on == sections.first() -> sections.last()
        event.key == Key.DirectionDown && on == sections.last() -> sections.first()
        else -> null
    }
    other?.let(onOther) != null
}

internal const val SETTING_ABOUT_TAG = "setting-about"
