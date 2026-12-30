package io.github.zimbrel.qorvel.tv.ui.language

import io.github.zimbrel.qorvel.core.profile.ViewerProfile

/** What a player is asked for: [audio] the most wanted first, and [subtitles] in the same way, null leaving them to the device. */
data class TrackLanguages(val audio: List<String>, val subtitles: List<String>?)

/** Those the profile chose; without a choice, the audio in the language of its screens, then in those of the [device], the preferred one first. */
fun ViewerProfile?.trackLanguages(device: List<String>) = TrackLanguages(
    audio = this?.audioLanguages ?: (listOfNotNull(this?.uiLanguage) + device).distinct(),
    subtitles = this?.subtitleLanguages,
)
