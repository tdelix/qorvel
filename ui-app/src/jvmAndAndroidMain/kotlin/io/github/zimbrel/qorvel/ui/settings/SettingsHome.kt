package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_add_source
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.settings_title
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.AppPage
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.rememberIsPhoneWindow
import org.jetbrains.compose.resources.stringResource

/**
 * The [sections] of the settings, a line for each: its name, and under it a few words of what it holds. Beside its page, the one [selected] is marked and
 * no line points on. [onAdd] is there as long as the app has no source: nothing else is as useful then.
 */
@Composable
internal fun SettingsHome(sections: List<ShownSection>, onOpen: (AppPage) -> Unit, modifier: Modifier = Modifier, selected: AppPage? = null, onAdd: (() -> Unit)? = null) =
    Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
        BasicText(stringResource(Res.string.settings_title), Modifier.padding(horizontal = 16.dp).padding(bottom = 4.dp).semantics { heading() }, style = text(22, CadranColors.Text, FontWeight.ExtraBold))
        onAdd?.let { add ->
            Box(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 48.dp).background(LocalUiAppColors.current.accent, ROUND).clickable(role = Role.Button, onClick = add).padding(horizontal = 18.dp),
                Alignment.Center,
            ) { BasicText(stringResource(Res.string.app_add_source), style = text(15, CadranColors.OnAccent, FontWeight.Bold)) }
        }
        sections.forEach { shown ->
            val page = shown.section.page
            val isSelected = page == selected
            val touched = if (selected == null) Modifier.clickable(role = Role.Button) { onOpen(page) } else Modifier.selectable(isSelected, role = Role.Tab) { onOpen(page) }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(ROUND).background(if (isSelected) CadranColors.SurfaceActive else Color.Transparent)
                    .then(touched).heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                SignImage(shown.section.sign, if (isSelected) LocalUiAppColors.current.accent else CadranColors.TextSecondary, 22.sp)
                Column(Modifier.weight(1f)) {
                    BasicText(stringResource(shown.section.title), style = text(16, CadranColors.Text, FontWeight.Bold))
                    BasicText(shown.holds, style = text(13, CadranColors.TextSecondary))
                }
                if (selected == null) SignImage(Sign.NEXT, CadranColors.TextSecondary, 18.sp)
            }
        }
    }

/** The settings of one section, in their order, those that follow each other for the same [profile] or for the device under one line that says it. */
@Composable
internal fun SectionPage(shown: ShownSection, profile: String?, onClose: (() -> Unit)?, isNotMade: Boolean, said: String?) =
    SettingsPage(stringResource(shown.section.title), onClose, isNotMade = isNotMade) {
        Column {
            shown.entries.forEachIndexed { at, entry ->
                val scope = entry.setting.scope
                if (profile != null && scope != shown.entries.getOrNull(at - 1)?.setting?.scope) BasicText(
                    scope.text(profile), Modifier.padding(top = if (at == 0) 0.dp else 12.dp).semantics { heading() }, style = text(13, CadranColors.TextSecondary, FontWeight.Bold),
                )
                EntryLine(entry)
            }
        }
        said?.let { Said(it) }
    }

/** A setting: its name, what it does where no page of its own tells it, and its value at the end of the line, under them once the texts are large. */
@Composable
internal fun EntryLine(entry: SettingEntry) {
    val touched = when (entry.touch) {
        SettingTouch.LEADS, SettingTouch.ACTS -> Modifier.clickable(role = Role.Button) { entry.onTouch() }
        SettingTouch.SWITCHES -> Modifier.toggleable(entry.isOn == true, enabled = entry.isOn != null, role = Role.Switch) { entry.onTouch() }
        SettingTouch.NONE -> Modifier.semantics(mergeDescendants = true) {}
    }
    val value = @Composable { modifier: Modifier, align: TextAlign ->
        entry.value?.let { BasicText(it, modifier, style = text(14, if (entry.isOn == true) LocalUiAppColors.current.accent else CadranColors.TextSecondary, FontWeight.Bold).copy(textAlign = align)) }
    }
    val isUnder = LocalDensity.current.fontScale >= LARGE_TEXTS
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).then(touched).then(if (entry.isTold) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier).padding(vertical = 7.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(stringResource(entry.title), style = text(16, CadranColors.Text, FontWeight.Bold))
            entry.about?.let { BasicText(it, style = text(13, CadranColors.TextSecondary)) }
            if (isUnder) value(Modifier, TextAlign.Start)
        }
        if (!isUnder) value(Modifier.widthIn(max = if (rememberIsPhoneWindow()) VALUE_WIDTH else WIDE_VALUE_WIDTH), TextAlign.End)
        if (entry.touch == SettingTouch.LEADS) SignImage(Sign.NEXT, CadranColors.TextSecondary, 18.sp)
    }
}

/** A page of the settings: the way back, unless it stands beside their menu, its title, and whether the last change could not be made. */
@Composable
internal fun SettingsPage(title: String, onClose: (() -> Unit)?, modifier: Modifier = Modifier, isNotMade: Boolean = false, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        onClose?.let { Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = it), Alignment.CenterStart) { BackLabel() } }
        BasicText(title, Modifier.semantics { heading() }, style = text(22, CadranColors.Text, FontWeight.ExtraBold))
        if (isNotMade) BasicText(stringResource(Res.string.profiles_failed), Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, style = text(15, ERROR))
        content()
    }

/** The page of one [setting]: its name, what it does and whom it holds for, [profile] being the one in use, then its choices. */
@Composable
internal fun SettingsPage(setting: Setting, profile: String?, onClose: () -> Unit, isNotMade: Boolean, choices: @Composable ColumnScope.() -> Unit) =
    SettingsPage(stringResource(setting.title), onClose, isNotMade = isNotMade) {
        Column {
            BasicText(stringResource(setting.about), style = text(13, CadranColors.TextSecondary))
            profile?.let { BasicText(setting.scope.text(it), Modifier.padding(top = 4.dp), style = text(13, CadranColors.TextSecondary, FontWeight.Bold)) }
        }
        choices()
    }

/** What came of a gesture, read aloud. */
@Composable
internal fun Said(what: String) = BasicText(what, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = text(15, CadranColors.Text))

internal val ROUND = RoundedCornerShape(10.dp)
private val ERROR = Color(0xFFF0686C)

/** What a value takes of a line at most, the name being what is looked for. */
private val VALUE_WIDTH = 152.dp
private val WIDE_VALUE_WIDTH = 300.dp
private const val LARGE_TEXTS = 1.3f
