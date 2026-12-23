package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind

/**
 * The tracks chosen for the channel that plays, over the languages wanted, for as long as that channel plays: its stream opened again,
 * another of its qualities or its replay goes on with them. [engine] takes them on the stream that plays, which is never opened again
 * for it; it finds the very same tracks again by itself, and [follow] their like in a stream made otherwise.
 */
class TrackChoices(private val engine: PlaybackEngine<*>) {
    private val chosen = mutableMapOf<TrackKind, PlaybackTrack>()

    /** Plays [track], unless its stream is gone. */
    fun choose(track: PlaybackTrack) {
        if (track !in engine.tracks.value) return
        engine.selectTrack(track)
        chosen[track.kind] = track
    }

    fun turnSubtitlesOff() {
        engine.turnSubtitlesOff()
        chosen -= TrackKind.SUBTITLE
    }

    /** Another channel is to play. */
    fun forget() {
        engine.forgetChoices()
        chosen.clear()
    }

    /** Runs while an item plays. */
    suspend fun follow() {
        engine.tracks.collect { offered ->
            for ((kind, track) in chosen) offered.likest(track)?.takeIf { it != engine.playing.value[kind] }?.let(engine::selectTrack)
        }
    }
}

/** What stands for [track] in another stream: itself, else the one of its language and name, else the first of its language. */
private fun List<PlaybackTrack>.likest(track: PlaybackTrack): PlaybackTrack? {
    val sameLanguage = filter { it.kind == track.kind && it.language != null && it.language == track.language }
    return firstOrNull { it == track } ?: sameLanguage.firstOrNull { it.label == track.label } ?: sameLanguage.firstOrNull()
}
