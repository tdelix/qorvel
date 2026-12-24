package io.github.zimbrel.qorvel.tv.ui.language

import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** What a player is asked for: [audio] the most wanted first, and [subtitles] in the same way, null leaving them to the device. */
data class TrackLanguages(val audio: List<String>, val subtitles: List<String>?)

/** The languages of the profile in use: that of the interface, as [InterfaceLanguage] shows it, and those of the tracks to play. */
class ProfileLanguage {
    private val current = MutableStateFlow<String?>(null)

    private val inUse = MutableStateFlow<ViewerProfile?>(null)

    /** A BCP 47 tag, or null: the system's language, also while the database is not open. */
    val tag: StateFlow<String?> = current.asStateFlow()

    /** Takes the languages stored in [store]; blocks on the database. */
    fun read(store: ProfileStore) {
        val profile = store.current()
        inUse.value = profile
        current.value = profile.uiLanguage
    }

    /** The languages of the tracks to play, [device] being those of the device, the preferred one first. */
    fun tracks(device: List<String>): TrackLanguages = inUse.value.tracks(device)

    /** [tracks], now and each time the profile in use makes them others; [device] is asked each time. */
    fun followTracks(device: () -> List<String>): Flow<TrackLanguages> = inUse.map { it.tracks(device()) }.distinctUntilChanged()

    private fun ViewerProfile?.tracks(device: List<String>) = TrackLanguages(
        audio = this?.audioLanguages ?: (listOfNotNull(this?.uiLanguage) + device).distinct(),
        subtitles = this?.subtitleLanguages,
    )
}
