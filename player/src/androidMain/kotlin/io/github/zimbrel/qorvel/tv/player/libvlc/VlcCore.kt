package io.github.zimbrel.qorvel.tv.player.libvlc

import android.view.Surface
import io.github.zimbrel.qorvel.tv.player.SoundFormat
import io.github.zimbrel.qorvel.tv.player.Subtitles
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize

/**
 * What the engine needs of libVLC, and no more: the JVM tests have another one, as its native code runs on a device only. Called on
 * the engine's worker, one call at a time: libVLC waits for its own threads there, for seconds at worst. [setSurface] alone is called on the
 * main thread, as libVLC wants it, and not during a [stop], which it would wait for.
 */
interface VlcCore {
    /** Plays [address], nothing else being open. */
    fun open(address: String, options: List<String>)

    /**
     * Pauses what plays, before it is stopped: a stop takes the network from libVLC, which finds there the end of the stream and plays out
     * the sound it has, for seconds, unless it is paused. It obeys within a few milliseconds, or not while it waits for bytes: it is
     * waited for [atMostMs], and may be stopped all the same.
     */
    fun silence(atMostMs: Long)

    /** Closes what is open. Once it returns, nothing of it is told to the [Listener] but what is already on its way to the main thread. */
    fun stop()

    fun resume()

    fun pause()

    /** Goes on from [positionMs], paused or not as it was. */
    fun seekTo(positionMs: Long)

    /** From 0 to 1. */
    fun setVolume(volume: Float)

    fun tracks(): VlcTracks

    fun selectAudio(id: Int)

    /** [NO_TRACK] for none. */
    fun selectSubtitle(id: Int)

    fun delivered(): VlcDelivered

    fun setSurface(surface: Surface?)

    /** Has the picture drawn on a surface that came after it began. */
    fun showPicture()

    /**
     * Has the views let go of by the main thread, called from the engine's thread once libVLC has stopped and before [release]: libVLC
     * announces the size of the picture from the main thread and reads its listener twice there; the release, made from another thread, would
     * take it away between the two. Returns when it is done, or soon after a main thread that is busy was waited for.
     */
    fun detachViews()

    /** Gives the surface and the native memory back; no call follows. */
    fun release()

    /** What libVLC tells, on the main thread. */
    interface Listener {
        fun onPlaying()

        fun onBuffering(percent: Float)

        fun onTime(positionMs: Long)

        /** The stream has a length, or another one. */
        fun onLength(durationMs: Long)

        /** Whether [seekTo] does something of the stream. */
        fun onSeekable(isSeekable: Boolean)

        /** The stream ended by itself. */
        fun onEnded()

        fun onError()

        /** [tracks] gives something else now. */
        fun onTracksChanged()

        /** A picture is on the surface. */
        fun onPicture()

        /** The size of the picture shown, where the output says it: [VlcTrack.size] says it otherwise. */
        fun onPictureSize(size: VideoSize)

        fun onSubtitles(subtitles: Subtitles)
    }

    companion object {
        /** The id libVLC gives to no track. */
        const val NO_TRACK = -1
    }
}

/** A track of libVLC; [kind] is null for a picture; [channels] is 0 and [size] null as long as its decoder has not said. */
data class VlcTrack(
    val id: Int, val kind: TrackKind?, val language: String?, val label: String?, val channels: Int = 0, val size: VideoSize? = null, val format: SoundFormat? = null,
)

/**
 * The format libVLC names [codec], in English whatever the device speaks. It knows no Atmos, and tells DTS-HD from DTS only until the sound
 * is decoded, if ever: neither is told.
 */
internal fun soundFormat(codec: String?): SoundFormat? = when (codec) {
    "A52 Audio (aka AC3)" -> SoundFormat.DOLBY_DIGITAL
    "A/52 B Audio (aka E-AC3)" -> SoundFormat.DOLBY_DIGITAL_PLUS
    "TrueHD Audio" -> SoundFormat.DOLBY_TRUEHD
    "DTS Audio" -> SoundFormat.DTS
    "MPEG AAC Audio" -> SoundFormat.AAC
    "MPEG Audio layer 3" -> SoundFormat.MP3
    "Opus Audio" -> SoundFormat.OPUS
    "Vorbis Audio" -> SoundFormat.VORBIS
    "FLAC (Free Lossless Audio Codec)" -> SoundFormat.FLAC
    "Apple Lossless Audio Codec" -> SoundFormat.ALAC
    // "MPEG Audio layer 1/2" says neither.
    else -> null
}

/**
 * The tracks of [kind] that are there, under the [ids] the player chooses them by, with what the stream [told] of them. libVLC keeps the two
 * apart: what it was told counts the tracks from 0 and keeps those that are gone, while the player may know them by their number in the
 * stream. Their numbers are the same, or else their order is, the last ones being those there.
 */
internal fun tracksThere(kind: TrackKind?, ids: List<Int>, told: List<VlcTrack>): List<VlcTrack> {
    val ofKind = told.filter { it.kind == kind }
    val byId = ofKind.associateBy { it.id }
    if (ids.all { it in byId }) return ids.map(byId::getValue)
    val last = ofKind.takeLast(ids.size)
    return ids.mapIndexed { index, id -> last.getOrNull(index)?.copy(id = id) ?: VlcTrack(id, kind, language = null, label = null) }
}

/** The tracks of what is open, and those that play. */
data class VlcTracks(val all: List<VlcTrack>, val audio: Int, val subtitle: Int)

data class VlcDelivered(val bytes: Long, val pictures: Long)
