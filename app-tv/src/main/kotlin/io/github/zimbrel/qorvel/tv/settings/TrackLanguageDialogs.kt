package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import io.github.zimbrel.qorvel.core.settings.ProfileLanguages
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_audio
import io.github.zimbrel.qorvel.resources.settings_audio_device_about
import io.github.zimbrel.qorvel.resources.settings_language_device
import io.github.zimbrel.qorvel.resources.settings_subtitles
import io.github.zimbrel.qorvel.resources.settings_subtitles_device_about
import io.github.zimbrel.qorvel.resources.settings_subtitles_off
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun trackLanguageName(tag: String): String = trackLanguageName(tag, LocalConfiguration.current.locales[0])

@Composable
private fun <T> offeredLanguages(chosen: String?, value: (String) -> T): List<Choice<T>> {
    val reader = LocalConfiguration.current.locales[0]
    return remember(chosen, reader) { offeredTrackLanguages(chosen, reader).map { Choice(value(it), trackLanguageName(it, reader)) } }
}

@Composable
internal fun AudioDialog(chosen: String?, onChoose: (String?) -> Unit, onCancel: () -> Unit) = ChoiceDialog(
    stringResource(Res.string.settings_audio),
    listOf(Choice<String?>(null, stringResource(Res.string.settings_language_device), stringResource(Res.string.settings_audio_device_about))) +
        offeredLanguages<String?>(chosen) { it },
    chosen, onChoose, onCancel,
)

/** [chosen] is empty for none of them, null for what the device says. */
@Composable
internal fun SubtitlesDialog(chosen: List<String>?, onChoose: (List<String>?) -> Unit, onCancel: () -> Unit) = ChoiceDialog(
    stringResource(Res.string.settings_subtitles),
    listOf(
        Choice<List<String>?>(null, stringResource(Res.string.settings_language_device), stringResource(Res.string.settings_subtitles_device_about)),
        Choice(emptyList(), stringResource(Res.string.settings_subtitles_off)),
    ) + offeredLanguages<List<String>?>(chosen?.firstOrNull(), ::listOf),
    chosen, onChoose, onCancel,
)

@Composable
internal fun subtitlesInUse(chosen: List<String>?): String = when {
    chosen == null -> stringResource(Res.string.settings_language_device)
    chosen.isEmpty() -> stringResource(Res.string.settings_subtitles_off)
    else -> trackLanguageName(chosen.first())
}
