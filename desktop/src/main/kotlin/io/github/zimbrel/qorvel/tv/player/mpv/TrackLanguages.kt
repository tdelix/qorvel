package io.github.zimbrel.qorvel.tv.player.mpv

import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import java.util.Locale
import java.util.MissingResourceException

/** A language as the screens compare them: `fr` for `fra` or `fre`, its region kept. Null when the stream does not say it. */
internal fun normalLanguage(language: String?): String? {
    val tag = language?.trim()?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return null
    val main = tag.substringBefore('-').lowercase()
    if (main == "und") return null
    val short = SHORT_NAMES[main] ?: main
    return if ('-' in tag) "$short-${tag.substringAfter('-')}" else short
}

/** The names of three letters, by the one of two. */
private val SHORT_NAMES: Map<String, String> by lazy {
    val terms = Locale.getISOLanguages().mapNotNull { short ->
        try {
            Locale.of(short).isO3Language.takeIf { it.isNotEmpty() }?.let { it to short }
        } catch (_: MissingResourceException) {
            null
        }
    }
    // Those of the libraries, which broadcasters use, where they are not the same.
    terms.toMap() + mapOf(
        "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "chi" to "zh", "cze" to "cs", "dut" to "nl", "fre" to "fr", "geo" to "ka",
        "ger" to "de", "gre" to "el", "ice" to "is", "mac" to "mk", "mao" to "mi", "may" to "ms", "per" to "fa", "rum" to "ro", "slo" to "sk",
        "tib" to "bo", "wel" to "cy",
    )
}

/**
 * Which tracks are to play: the one selected where the stream has the very same, else the first in the languages wanted, else, for the sound
 * alone, the stream's own. The rules of `TrackChoices`, which the engines of Android share and :player keeps to itself for now.
 */
internal class TracksWanted {
    private var audio: PlaybackTrack? = null
    private var subtitle: PlaybackTrack? = null
    private var isWithoutSubtitles = false
    private var audioLanguages: List<String> = emptyList()
    private var subtitleLanguages: List<String> = emptyList()

    fun want(audio: List<String>, subtitles: List<String>) {
        audioLanguages = audio
        subtitleLanguages = subtitles
    }

    fun select(track: PlaybackTrack) {
        when (track.kind) {
            TrackKind.AUDIO -> audio = track
            TrackKind.SUBTITLE -> {
                subtitle = track
                isWithoutSubtitles = false
            }
        }
    }

    fun turnSubtitlesOff() {
        subtitle = null
        isWithoutSubtitles = true
    }

    fun forget() {
        audio = null
        subtitle = null
        isWithoutSubtitles = false
    }

    /** The languages to start in, before the tracks are known. */
    fun audioFirst(): List<String> = (listOfNotNull(audio?.language) + audioLanguages).distinct()

    fun subtitlesFirst(): List<String> = if (isWithoutSubtitles) emptyList() else (listOfNotNull(subtitle?.language) + subtitleLanguages).distinct()

    /** The sound of [tracks] to play, where the stream plays the one of id [current] by itself. */
    fun audioAmong(tracks: List<PlaybackTrack>, current: String?): PlaybackTrack? {
        val sounds = tracks.filter { it.kind == TrackKind.AUDIO }
        return sounds.firstOrNull { it.isSameAs(audio) } ?: sounds.inFirstOf(audioLanguages) ?: sounds.firstOrNull { it.id == current } ?: sounds.firstOrNull()
    }

    fun subtitleAmong(tracks: List<PlaybackTrack>): PlaybackTrack? {
        if (isWithoutSubtitles) return null
        val texts = tracks.filter { it.kind == TrackKind.SUBTITLE }
        return texts.firstOrNull { it.isSameAs(subtitle) } ?: texts.inFirstOf(subtitleLanguages)
    }

    /** The very language first, then the same one of another region. */
    private fun List<PlaybackTrack>.inFirstOf(languages: List<String>): PlaybackTrack? = languages.firstNotNullOfOrNull { wanted ->
        val language = normalLanguage(wanted) ?: return@firstNotNullOfOrNull null
        firstOrNull { it.language == language } ?: firstOrNull { it.language?.substringBefore('-') == language.substringBefore('-') }
    }
}
