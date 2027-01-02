package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.device.InterfaceSetting
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.interface_touch
import io.github.zimbrel.qorvel.resources.interface_touch_about
import io.github.zimbrel.qorvel.resources.interface_tv
import io.github.zimbrel.qorvel.resources.interface_tv_about
import io.github.zimbrel.qorvel.resources.settings_colors_accent
import io.github.zimbrel.qorvel.resources.settings_colors_accent_place
import io.github.zimbrel.qorvel.resources.settings_colors_background
import io.github.zimbrel.qorvel.resources.settings_colors_black
import io.github.zimbrel.qorvel.resources.settings_colors_hue
import io.github.zimbrel.qorvel.resources.settings_colors_ink
import io.github.zimbrel.qorvel.resources.settings_colors_night
import io.github.zimbrel.qorvel.resources.settings_colors_original
import io.github.zimbrel.qorvel.resources.settings_colors_slate
import io.github.zimbrel.qorvel.resources.settings_interface_automatic_about
import io.github.zimbrel.qorvel.resources.settings_language_device
import io.github.zimbrel.qorvel.resources.settings_language_device_now
import io.github.zimbrel.qorvel.resources.settings_level_automatic
import io.github.zimbrel.qorvel.resources.settings_level_automatic_about
import io.github.zimbrel.qorvel.resources.settings_level_automatic_about_unmeasured
import io.github.zimbrel.qorvel.resources.settings_level_automatic_now
import io.github.zimbrel.qorvel.resources.settings_level_light
import io.github.zimbrel.qorvel.resources.settings_level_light_about
import io.github.zimbrel.qorvel.resources.settings_level_rich
import io.github.zimbrel.qorvel.resources.settings_level_rich_about
import io.github.zimbrel.qorvel.resources.settings_level_standard
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.language.OFFERED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.language.languageName
import io.github.zimbrel.qorvel.tv.ui.language.offeredLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.freeAccent
import io.github.zimbrel.qorvel.tv.ui.theme.hueNear
import io.github.zimbrel.qorvel.tv.ui.theme.hueOf
import io.github.zimbrel.qorvel.tv.ui.theme.readableAccent
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.profiles.rememberPinnedChanges
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A language the texts are written in, by its [tag] and as it calls itself. */
data class OfferedLanguage(val tag: String, val name: String) {
    companion object {
        /** All of them. */
        fun all(): List<OfferedLanguage> = OFFERED_LANGUAGES.map { OfferedLanguage(it, languageName(it)) }
    }
}

/** The level this device is used at, [automatic] being the one its hardware gives, or the same for all where it is not [isMeasured], and how it asks to change it: from a child's profile, its [pin] is asked for. */
class RenderingSettings(val automatic: RenderLevel, val setting: Flow<RenderSetting>, val choose: (RenderSetting, PinPass?) -> Deferred<SettingEnd>, val pin: PinSource? = null, val isMeasured: Boolean = true) {
    companion object {
        /** Null where the app has no level to choose. */
        fun of(data: AppData, pin: PinSource? = null, isMeasured: Boolean = true): RenderingSettings? = data.automaticLevel?.let { RenderingSettings(it, data.renderSetting(), data::chooseRendering, pin, isMeasured) }
    }
}

/** The interface of this device, and how it asks to change it: from a child's profile, its [pin] is asked for. */
class InterfaceSettings(val setting: StateFlow<InterfaceSetting>, val choose: (AppInterface?, PinPass?) -> Deferred<SettingEnd>, val pin: PinSource? = null) {
    companion object {
        /** Null where the app has one interface alone. */
        fun of(data: AppData, choices: InterfaceChoices?, pin: PinSource? = null): InterfaceSettings? =
            choices?.let { InterfaceSettings(it.setting, { wanted, pass -> data.settingTheDevice(pass) { it.choose(wanted) } }, pin) }
    }
}

/** What an interface is for the user, by its name. */
val AppInterface.title: StringResource get() = if (this == AppInterface.TV) Res.string.interface_tv else Res.string.interface_touch

/** Whom it is made for. */
val AppInterface.about: StringResource get() = if (this == AppInterface.TV) Res.string.interface_tv_about else Res.string.interface_touch_about

/** The interface in use, as the line of the settings says it: left to the app, with what that gives. */
@Composable
fun interfaceInUse(setting: InterfaceSetting): String =
    setting.chosen?.let { stringResource(it.title) } ?: stringResource(Res.string.settings_level_automatic_now, stringResource(setting.automatic.title))

/** Null until it is read. */
@Composable
private fun RenderingSettings.chosen(): RenderSetting? = produceState<RenderSetting?>(null, this) { setting.collect { value = it } }.value

/** [setting] as it is shown: left to the app, with the level that gives. */
@Composable
private fun RenderingSettings.nameOf(setting: RenderSetting): String =
    setting.forced?.let { stringResource(it.title) } ?: stringResource(Res.string.settings_level_automatic_now, stringResource(automatic.title))

private val RenderLevel.title: StringResource
    get() = when (this) {
        RenderLevel.LIGHT -> Res.string.settings_level_light
        RenderLevel.STANDARD -> Res.string.settings_level_standard
        RenderLevel.RICH -> Res.string.settings_level_rich
    }

/** The level in use, null until it is read. */
@Composable
internal fun RenderingSettings.inUse(): String? = chosen()?.let { nameOf(it) }

/** The language in use, by its own name: that of the device, or the one [chosen] among [languages]. */
@Composable
internal fun languageInUse(languages: List<OfferedLanguage>, chosen: String?): String =
    languages.named(chosen)?.name ?: stringResource(Res.string.settings_language_device_now, languageName(LocalViewerLocale.current.toLanguageTag()))

/** The level of the device: the one its hardware gives, or one of the three. A touch chooses it; what plays goes on, and the next stream has it. */
@Composable
internal fun LevelPage(rendering: RenderingSettings, profile: String?, onClose: () -> Unit) {
    val chosen = rendering.chosen()
    var isNotMade by remember { mutableStateOf(false) }
    val changes = rememberPinnedChanges(rendering.pin)
    SettingsPage(Setting.EFFECTS, profile, onClose, isNotMade) {
        RenderSetting.entries.forEach { setting ->
            val about = when (setting) {
                RenderSetting.AUTOMATIC ->
                    if (rendering.isMeasured) stringResource(Res.string.settings_level_automatic_about)
                    else stringResource(Res.string.settings_level_automatic_about_unmeasured, stringResource(rendering.automatic.title))
                RenderSetting.LIGHT -> stringResource(Res.string.settings_level_light_about)
                RenderSetting.STANDARD -> null
                RenderSetting.RICH -> stringResource(Res.string.settings_level_rich_about)
            }
            Choice(rendering.nameOf(setting), setting == chosen, about = about) {
                // What is in place may not be read yet, as a list is refreshed: a touch counts all the same.
                if (setting != chosen) changes({ pass -> rendering.choose(setting, pass) }) { isNotMade = it != SettingEnd.DONE }
            }
        }
    }
}

/** The interface of the device: the one QorveL recognises it for, or one of the two. A touch chooses it: the app starts again where it is another one. */
@Composable
internal fun InterfacePage(interfaces: InterfaceSettings, profile: String?, onClose: () -> Unit) {
    val setting = interfaces.setting.collectAsState().value
    var isNotMade by remember { mutableStateOf(false) }
    val changes = rememberPinnedChanges(interfaces.pin)
    SettingsPage(Setting.INTERFACE, profile, onClose, isNotMade) {
        (listOf(null) + AppInterface.entries).forEach { wanted ->
            val about = if (wanted == null) stringResource(Res.string.settings_interface_automatic_about, stringResource(setting.automatic.title)) else stringResource(wanted.about)
            Choice(stringResource(wanted?.title ?: Res.string.settings_level_automatic), wanted == setting.chosen, about = about) {
                if (wanted != setting.chosen) changes({ pass -> interfaces.choose(wanted, pass) }) { isNotMade = it != SettingEnd.DONE }
            }
        }
    }
}

private fun List<OfferedLanguage>.named(tag: String?): OfferedLanguage? = offeredLanguage(tag).let { offered -> firstOrNull { it.tag == offered } }

/** The language of the texts, the dates and the guide: that of the device, or one of [languages]. A touch chooses it. */
@Composable
internal fun LanguagePage(languages: List<OfferedLanguage>, chosen: String?, profile: String?, onChoose: (String?) -> Deferred<Boolean>, onClose: () -> Unit) {
    var isNotMade by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SettingsPage(Setting.LANGUAGE, profile, onClose, isNotMade) {
        val known = languages.named(chosen)?.tag
        (listOf(null to stringResource(Res.string.settings_language_device)) + languages.map { it.tag to it.name }).forEach { (tag, name) ->
            Choice(name, tag == known) {
                // The one in place is not asked for again: the guides would be looked through for nothing.
                if (tag != known || known != chosen) onChoose(tag).let { kept -> scope.launch { isNotMade = !kept.await() } }
            }
        }
    }
}

/** The accent and the background of the screens. A touch chooses, and the screens around take them at once. */
@Composable
internal fun ColorsPage(chosen: ChosenColors, profile: String?, onChange: ((ChosenColors) -> ChosenColors) -> Deferred<Boolean>, onClose: () -> Unit) {
    var isNotMade by remember { mutableStateOf(false) }
    // The hue under the finger, until it is the one in use.
    var aimed by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    fun change(to: (ChosenColors) -> ChosenColors) {
        val kept = onChange(to)
        val hue = aimed
        scope.launch {
            isNotMade = !kept.await()
            if (aimed == hue) aimed = null
        }
    }

    SettingsPage(Setting.COLORS, profile, onClose, isNotMade) {
        Part(Res.string.settings_colors_accent)
        FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
            ACCENTS.forEachIndexed { at, accent ->
                val isChosen = accent == chosen.accent
                val name = stringResource(Res.string.settings_colors_accent_place, at + 1, ACCENTS.size)
                Box(
                    Modifier.size(52.dp).border(3.dp, if (isChosen) CadranColors.Text else Color.Transparent, CircleShape)
                        .selectable(isChosen, role = Role.RadioButton) { change { it.copy(accent = accent) } }.semantics { contentDescription = name },
                    Alignment.Center,
                ) { Box(Modifier.size(38.dp).background(readableAccent(accent), CircleShape)) }
            }
        }
        Part(Res.string.settings_colors_hue)
        HueSlider(aimed ?: hueNear(chosen.accent), isChosen = aimed != null || hueOf(chosen.accent) != null, onAim = { aimed = it }) { hue -> change { it.copy(accent = freeAccent(hue)) } }
        ColorsPreview(aimed?.let { chosen.copy(accent = freeAccent(it)) } ?: chosen)
        Part(Res.string.settings_colors_background)
        CadranBackground.entries.forEach { background ->
            Choice(stringResource(background.title), background == chosen.background, background.color) { change { it.copy(background = background) } }
        }
        if (chosen != ChosenColors()) GuideButton(stringResource(Res.string.settings_colors_original), isMain = false) { change { ChosenColors() } }
    }
}

@Composable
private fun Part(title: StringResource) =
    BasicText(stringResource(title), Modifier.padding(top = 8.dp).semantics { heading() }, style = text(16, CadranColors.Text, FontWeight.Bold))

@Composable
internal fun Choice(name: String, isChosen: Boolean, color: Color? = null, about: String? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND).border(1.dp, if (isChosen) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
        .selectable(isChosen, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    color?.let { Box(Modifier.size(28.dp).background(it, CircleShape).border(1.dp, CadranColors.HairlineStrong, CircleShape)) }
    Column(Modifier.weight(1f)) {
        BasicText(name, style = text(16, CadranColors.Text, if (isChosen) FontWeight.Bold else FontWeight.Normal))
        about?.let { BasicText(it, style = text(13, CadranColors.TextSecondary)) }
    }
}

internal val CadranBackground.title: StringResource
    get() = when (this) {
        CadranBackground.NIGHT -> Res.string.settings_colors_night
        CadranBackground.SLATE -> Res.string.settings_colors_slate
        CadranBackground.BLACK -> Res.string.settings_colors_black
        CadranBackground.INK -> Res.string.settings_colors_ink
    }
