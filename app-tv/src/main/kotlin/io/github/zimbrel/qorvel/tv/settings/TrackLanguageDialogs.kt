package io.github.zimbrel.qorvel.tv.settings

import android.icu.text.Collator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_audio
import io.github.zimbrel.qorvel.resources.settings_audio_device_about
import io.github.zimbrel.qorvel.resources.settings_language_device
import io.github.zimbrel.qorvel.resources.settings_subtitles
import io.github.zimbrel.qorvel.resources.settings_subtitles_device_about
import io.github.zimbrel.qorvel.resources.settings_subtitles_off
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import java.util.Locale
import org.jetbrains.compose.resources.stringResource

/** Others that the channels of Europe and of their viewers have tracks in, past those of the app. */
private val OTHER_LANGUAGES = setOf(
    "ar", "bg", "bs", "ca", "cs", "da", "el", "et", "fi", "he", "hi", "hr", "hu", "is", "it", "ja", "ko", "lt", "lv", "mk", "no", "pl", "pt",
    "ro", "ru", "sk", "sl", "sq", "sr", "sv", "tr", "uk", "zh",
)

/** The name of the language [tag] in [reader]'s, as a title. */
internal fun trackLanguageName(tag: String, reader: Locale): String = Locale.forLanguageTag(tag).getDisplayLanguage(reader).replaceFirstChar { it.titlecase(reader) }

@Composable
internal fun trackLanguageName(tag: String): String = trackLanguageName(tag, LocalConfiguration.current.locales[0])

/** Those to choose from, as [reader] looks for them: the languages of the app, then the others, each by name; [chosen] is always one of them. */
internal fun offeredTrackLanguages(chosen: String?, reader: Locale): List<String> {
    val byName = compareBy(Collator.getInstance(reader)) { tag: String -> trackLanguageName(tag, reader) }
    return TRANSLATED_LANGUAGES.sortedWith(byName) + (OTHER_LANGUAGES + listOfNotNull(chosen) - TRANSLATED_LANGUAGES).sortedWith(byName)
}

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
