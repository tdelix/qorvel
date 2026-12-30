package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_audio_device_about
import io.github.zimbrel.qorvel.resources.settings_language_device
import io.github.zimbrel.qorvel.resources.settings_subtitles_device_about
import io.github.zimbrel.qorvel.resources.settings_subtitles_off
import io.github.zimbrel.qorvel.tv.settings.offeredTrackLanguages
import io.github.zimbrel.qorvel.tv.settings.trackLanguageName
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The language of the sound the profile chose, null for what the device says. */
@Composable
internal fun audioInUse(chosen: String?): String = chosen?.let { trackLanguageName(it, LocalViewerLocale.current) } ?: stringResource(Res.string.settings_language_device)

/** The same for the subtitles, empty for none of them. */
@Composable
internal fun subtitlesInUse(chosen: List<String>?): String =
    if (chosen == null) stringResource(Res.string.settings_language_device) else chosen.firstOrNull()?.let { trackLanguageName(it, LocalViewerLocale.current) } ?: stringResource(Res.string.settings_subtitles_off)

/** The language of the sound: what the device says, or one of those the channels have. A touch chooses it, for what plays already too. */
@Composable
internal fun AudioPage(chosen: String?, profile: String?, onChoose: (String?) -> Deferred<Boolean>, onClose: () -> Unit) = TrackPage(
    Setting.AUDIO, profile,
    listOf(Offered<String?>(null, stringResource(Res.string.settings_language_device), stringResource(Res.string.settings_audio_device_about))) + offered(chosen) { it },
    chosen, onChoose, onClose,
)

/** The same for the subtitles, with none of them, which is not what the device says. */
@Composable
internal fun SubtitlesPage(chosen: List<String>?, profile: String?, onChoose: (List<String>?) -> Deferred<Boolean>, onClose: () -> Unit) = TrackPage(
    Setting.SUBTITLES, profile,
    listOf(
        Offered<List<String>?>(null, stringResource(Res.string.settings_language_device), stringResource(Res.string.settings_subtitles_device_about)),
        Offered(emptyList(), stringResource(Res.string.settings_subtitles_off)),
    ) + offered(chosen?.firstOrNull(), ::listOf),
    chosen, onChoose, onClose,
)

private class Offered<out T>(val value: T, val name: String, val about: String? = null)

/** In the words of the reader, and in their order. */
@Composable
private fun <T> offered(chosen: String?, value: (String) -> T): List<Offered<T>> {
    val reader = LocalViewerLocale.current
    return remember(chosen, reader) { offeredTrackLanguages(chosen, reader).map { Offered(value(it), trackLanguageName(it, reader)) } }
}

@Composable
private fun <T> TrackPage(setting: Setting, profile: String?, all: List<Offered<T>>, chosen: T, onChoose: (T) -> Deferred<Boolean>, onClose: () -> Unit) {
    var isNotMade by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SettingsPage(setting, profile, onClose, isNotMade) {
        all.forEach { offered ->
            Choice(offered.name, offered.value == chosen, about = offered.about) {
                if (offered.value != chosen) onChoose(offered.value).let { kept -> scope.launch { isNotMade = !kept.await() } }
            }
        }
    }
}
