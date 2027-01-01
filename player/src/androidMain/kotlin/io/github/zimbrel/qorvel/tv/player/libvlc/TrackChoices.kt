package io.github.zimbrel.qorvel.tv.player.libvlc

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind

/**
 * Which tracks are to play, as the Media3 engine tells: the one selected where the stream has the very same, else the first in the languages
 * wanted, else, for the sound alone, the stream's own.
 *
 * @param deviceSubtitles the languages of the captions of the device, for whoever leaves them to it.
 */
internal class TrackChoices(private val deviceSubtitles: () -> List<String>) {
    private var audio: PlaybackTrack? = null
    private var subtitle: PlaybackTrack? = null
    private var subtitlesOff = false
    private var audioLanguages: List<String> = emptyList()
    private var subtitleLanguages: List<String>? = null

    fun want(audio: List<String>, subtitles: List<String>?) {
        audioLanguages = audio
        subtitleLanguages = subtitles
    }

    fun select(track: PlaybackTrack) {
        when (track.kind) {
            TrackKind.AUDIO -> audio = track
            TrackKind.SUBTITLE -> {
                subtitle = track
                subtitlesOff = false
            }
        }
    }

    fun turnSubtitlesOff() {
        subtitle = null
        subtitlesOff = true
    }

    fun forget() {
        audio = null
        subtitle = null
        subtitlesOff = false
    }

    /** The languages to start the sound in, before the tracks are known. */
    fun soundFirst(): List<String> = (listOfNotNull(audio?.language) + audioLanguages).distinct()

    /** The languages to start the subtitles in: those read ahead before the tracks are known would be lost. */
    fun subtitlesFirst(): List<String> = if (subtitlesOff) emptyList() else (listOfNotNull(subtitle?.language) + (subtitleLanguages ?: deviceSubtitles())).distinct()

    /** The sound among [tracks] to play, where the stream plays the one of id [current] by itself. */
    fun audioAmong(tracks: List<PlaybackTrack>, current: String?): PlaybackTrack? {
        val sounds = tracks.filter { it.kind == TrackKind.AUDIO }
        return audioWanted(tracks) ?: sounds.firstOrNull { it.id == current } ?: sounds.firstOrNull()
    }

    /** The sound among [tracks] that was asked for, null when the stream is to play its own. */
    fun audioWanted(tracks: List<PlaybackTrack>): PlaybackTrack? {
        val sounds = tracks.filter { it.kind == TrackKind.AUDIO }
        return sounds.firstOrNull { it.isSameAs(audio) } ?: sounds.inFirstOf(audioLanguages)
    }

    fun subtitleAmong(tracks: List<PlaybackTrack>): PlaybackTrack? {
        if (subtitlesOff) return null
        val texts = tracks.filter { it.kind == TrackKind.SUBTITLE }
        return texts.firstOrNull { it.isSameAs(subtitle) } ?: texts.inFirstOf(subtitleLanguages ?: deviceSubtitles())
    }

    /** The very language first, then the same one of another region. */
    private fun List<PlaybackTrack>.inFirstOf(languages: List<String>): PlaybackTrack? = languages.firstNotNullOfOrNull { wanted ->
        val language = normalLanguage(wanted) ?: return@firstNotNullOfOrNull null
        firstOrNull { it.language == language } ?: firstOrNull { it.language?.substringBefore('-') == language.substringBefore('-') }
    }
}

/** As Media3 names it, `fr` for `fra` or `fre`: the screens compare the tracks of both engines. Null when the stream does not say it. */
@OptIn(UnstableApi::class)
internal fun normalLanguage(language: String?): String? = language?.takeIf { it.isNotBlank() && it != "und" }?.let(Util::normalizeLanguageCode)
