package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.settings.ProfileLanguages
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_sound_mono
import io.github.zimbrel.qorvel.resources.live_sound_stereo
import io.github.zimbrel.qorvel.resources.live_track
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import java.text.Collator
import java.util.Locale
import org.jetbrains.compose.resources.stringResource

/** The name of the language [tag] in [reader]'s, as a title. */
fun trackLanguageName(tag: String, reader: Locale): String = Locale.forLanguageTag(tag).getDisplayLanguage(reader).replaceFirstChar { it.titlecase(reader) }

/** [track] told by its language in that of the [reader], by its name without one, else by its place among [tracks]. */
@Composable
fun trackName(track: PlaybackTrack, tracks: List<PlaybackTrack>, reader: Locale): String =
    track.language?.let { trackLanguageName(it, reader) } ?: track.label ?: stringResource(Res.string.live_track, tracks.indexOfFirst(track::isSameAs) + 1)

/** The [name] of [track] with what is known of its sound, as « French · 5.1 · Dolby Digital+ »: what tells two sounds of one language apart. */
@Composable
fun trackLine(track: PlaybackTrack, name: String): String =
    listOfNotNull(name, track.sound?.channels?.let { channelsName(it) }, track.sound?.format?.title).joinToString(SEPARATOR)

/** The [line] of a track with its [number], which nothing else tells from another one. */
@Composable
fun numberedTrack(line: String, number: Int): String = line + SEPARATOR + stringResource(Res.string.live_track, number)

/** How [channels] are laid out, null for a number that does not say it. */
@Composable
fun channelsName(channels: Int?): String? = when (channels) {
    1 -> stringResource(Res.string.live_sound_mono)
    2 -> stringResource(Res.string.live_sound_stereo)
    6 -> SURROUND_5_1
    8 -> SURROUND_7_1
    else -> null
}

private const val SEPARATOR = " · "
private const val SURROUND_5_1 = "5.1"
private const val SURROUND_7_1 = "7.1"

/** Those to choose from, as [reader] looks for them: the languages of the app, then the others, each by name; [chosen] is always one of them. */
fun offeredTrackLanguages(chosen: String?, reader: Locale): List<String> {
    val byName = compareBy(Collator.getInstance(reader)) { tag: String -> trackLanguageName(tag, reader) }
    return TRANSLATED_LANGUAGES.sortedWith(byName) + (ProfileLanguages.OTHER_TRACKS + listOfNotNull(chosen) - TRANSLATED_LANGUAGES).sortedWith(byName)
}
