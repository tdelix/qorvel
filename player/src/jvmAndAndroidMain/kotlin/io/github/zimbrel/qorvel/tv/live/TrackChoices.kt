package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind

/**
 * The tracks chosen for the channel that plays, over the languages wanted, for as long as that channel plays: its stream opened again,
 * another of its qualities or its replay goes on with them. [engine] takes them on the stream that plays, which is never opened again
 * for it; it finds the very same tracks again by itself, and [follow] their like in a stream made otherwise. What was [left] of the same
 * channel on another engine is taken up again.
 */
class TrackChoices(private val engine: PlaybackEngine<*>, left: TracksLeft? = null) {
    private val chosen = left?.tracks.orEmpty().associateByTo(mutableMapOf()) { it.kind }
    private var areSubtitlesOff = left?.areSubtitlesOff == true

    init {
        if (areSubtitlesOff) engine.turnSubtitlesOff()
    }

    /** What is chosen now, for the engine that is to play the channel next. */
    val left: TracksLeft get() = TracksLeft(chosen.values.toList(), areSubtitlesOff)

    /** Plays [track], unless its stream is gone. */
    fun choose(track: PlaybackTrack) {
        // Its sound may have been learnt since it was listed.
        val offered = engine.tracks.value.firstOrNull(track::isSameAs) ?: return
        engine.selectTrack(offered)
        chosen[track.kind] = offered
        if (track.kind == TrackKind.SUBTITLE) areSubtitlesOff = false
    }

    fun turnSubtitlesOff() {
        engine.turnSubtitlesOff()
        chosen -= TrackKind.SUBTITLE
        areSubtitlesOff = true
    }

    /** Another channel is to play. */
    fun forget() {
        engine.forgetChoices()
        chosen.clear()
        areSubtitlesOff = false
    }

    /** Runs while an item plays. */
    suspend fun follow() {
        engine.tracks.collect { offered ->
            for ((kind, track) in chosen) offered.likest(track)?.takeUnless { it.isSameAs(engine.playing.value[kind]) }?.let(engine::selectTrack)
        }
    }
}

/** The tracks chosen for a channel, and whether its subtitles were turned off. */
class TracksLeft internal constructor(internal val tracks: List<PlaybackTrack>, internal val areSubtitlesOff: Boolean)

/** What stands for [track] in another stream: itself, else the one of its language and name, else the first of its language. */
private fun List<PlaybackTrack>.likest(track: PlaybackTrack): PlaybackTrack? {
    val sameLanguage = filter { it.kind == track.kind && it.language != null && it.language == track.language }
    return firstOrNull(track::isSameAs) ?: sameLanguage.firstOrNull { it.label == track.label } ?: sameLanguage.firstOrNull()
}
