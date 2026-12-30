package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.core.device.EngineChoice
import kotlinx.coroutines.flow.StateFlow

/**
 * A playback engine behind which the screens never see Media3 or libVLC.
 *
 * [S] is the video output the engine draws on: an Android surface for the TV engines, something else
 * for a desktop engine, which is why the interface does not name an Android type.
 * Nothing here may depend on app-tv outside `tv.player`: screens, theme and render level come in as
 * parameters (PlayerPackageIsolationTest).
 */
interface PlaybackEngine<S : Any> {
    /** Where the engine stands; [PlaybackState.Failed] carries a typed error. */
    val state: StateFlow<PlaybackState>

    /** Audio and subtitle tracks of the current item, empty until the engine knows them and from [stop] on. */
    val tracks: StateFlow<List<PlaybackTrack>>

    /** Which of [tracks] plays of each kind, known no later than they are; no subtitle one while none is shown. */
    val playing: StateFlow<Map<TrackKind, PlaybackTrack>>

    /**
     * Size of the decoded picture, null until the first one: the screen owns the surface and keeps the
     * picture's proportions with it.
     */
    val videoSize: StateFlow<VideoSize?>

    /** What the current item plays, null until the engine knows its tracks. */
    val streamInfo: StateFlow<StreamInfo?>

    /**
     * What is to be read over the picture now, nothing between two subtitles included. Null without a chosen subtitle track, for the
     * screen to make nothing for them, and from [prepare] and [stop] on: none outlives the item it came with.
     */
    val subtitles: StateFlow<Subtitles?>

    /** Position in the current item, in milliseconds: its [PlaybackItem.startMs] after [prepare], 0 after [stop]. */
    val positionMs: Long

    /**
     * How long the current item lasts, in milliseconds: null until the engine knows, for a live, and from [prepare] and [stop] on. A
     * stream that tells no duration keeps it null.
     */
    val durationMs: Long?

    /**
     * Whether [seekTo] moves within the current item: null until the engine knows, and for good unless the item [PlaybackItem.isMovable].
     * False where its length is not known, or where its server gives it from its beginning only.
     */
    val isSeekable: Boolean?

    /**
     * What the stream gave since the last [prepare]: what tells a stream that still plays from one that stays open without giving
     * anything. Cheap enough to be read every second.
     */
    fun delivered(): Delivered

    /**
     * Loads [item], replacing the previous one: state [PlaybackState.Preparing], no track yet. An item of
     * a type the engine cannot read at all is refused at once: [PlaybackState.Failed], nothing prepared.
     */
    fun prepare(item: PlaybackItem)

    /** Starts or resumes playback of the prepared item; fails when nothing is prepared. */
    fun play()

    /** Pauses playback, keeping the item and the position (Play/Pause key). */
    fun pause()

    /**
     * Goes on from [positionMs] in the current item, paused or not as it was: [positionMs] is where it is at once. What is not loaded is asked
     * of the server, the connection of what was being loaded closed first. Does nothing unless the item [isSeekable].
     */
    fun seekTo(positionMs: Long)

    /** Stops and frees the decoder and the connection; the item is kept but must be prepared again. */
    fun stop()

    /**
     * Selects one of [tracks] on the stream that plays, whatever the languages wanted; a track the engine did not offer is refused. It
     * holds for the next items that have the very same track, as a stream opened again has, until [forgetChoices].
     */
    fun selectTrack(track: PlaybackTrack)

    /** Shows no subtitles, whatever the languages wanted, for the next items too, until one is selected or [forgetChoices]. */
    fun turnSubtitlesOff()

    /** Back to the languages wanted, for what plays as for the next items. */
    fun forgetChoices()

    /**
     * BCP 47 languages wanted for audio and subtitles, most wanted first, for what plays as for the next tracks. Without a track in one of
     * them, the stream's own default plays. Null [subtitles] leave them to the caption settings of the device.
     */
    fun setPreferredLanguages(audio: List<String>, subtitles: List<String>?)

    /**
     * Cuts the sound, or gives it back, for what plays as for the next items: the stream goes on as it was, neither paused nor opened again.
     * Nothing is done by an engine whose screens have no such control, that of the device being enough.
     */
    fun setMuted(isMuted: Boolean) = Unit

    /**
     * Draws on [surface], or on nothing when null. The surface belongs to the screen: [prepare] and [stop]
     * never give it back, so the last picture stays on it until the next item draws.
     */
    fun setSurface(surface: S?)

    /** Frees everything and gives the surface back; the engine accepts no call afterwards. */
    fun release()
}

/**
 * What the engine plays: the stream address and the request headers of the channel.
 *
 * @property startMs where the item starts, given with it: opened there at once, never from its beginning and moved after, for that
 * would ask the server twice. Only for what has a length, a live starts where it is.
 * @property isRecording whether the address always gives the same programme from its beginning, where that of a live gives the present. Cut
 * short, it fails rather than start over: only the caller can ask for the rest.
 * @property engine what is to read it, for an engine that holds several.
 * @property isMovable whether the viewer may move within it: its server is then asked, with the stream itself, if it gives it in parts. Never
 * for a live, some panels refusing a part of one.
 * @property keptAs the film it is, for an engine that keeps what opens it and asks for less the next time; null to keep nothing of it.
 */
class PlaybackItem(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val isRecording: Boolean = false,
    val engine: EngineChoice = EngineChoice.AUTOMATIC,
    val startMs: Long = 0,
    val isMovable: Boolean = false,
    val keptAs: KeptName? = null,
) {
    init {
        require(startMs >= 0) { "A start before the beginning" }
    }

    /** The same, for [engine] to read. */
    fun readBy(engine: EngineChoice): PlaybackItem = PlaybackItem(url, headers, isRecording, engine, startMs, isMovable, keptAs)

    override fun equals(other: Any?): Boolean = other is PlaybackItem && url == other.url && headers == other.headers &&
        isRecording == other.isRecording && engine == other.engine && startMs == other.startMs && isMovable == other.isMovable && keptAs == other.keptAs

    override fun hashCode(): Int = listOf(url, headers, isRecording, engine, startMs, isMovable, keptAs).hashCode()

    /** Never the address nor a header value: Xtream and Stalker addresses carry the account. */
    override fun toString(): String = "PlaybackItem(headers=${headers.keys})"
}

sealed interface PlaybackState {
    data object Idle : PlaybackState

    data object Preparing : PlaybackState

    data object Playing : PlaybackState

    data object Paused : PlaybackState

    /** [PlaybackEngine.play] was asked, but another app has the sound for a moment: playback goes on by itself after. */
    data object Held : PlaybackState

    /**
     * The system paused for good: another app has the sound, or the headphones are gone. Nothing goes on before
     * [PlaybackEngine.play] is asked again, as after [PlaybackEngine.pause].
     */
    data object Interrupted : PlaybackState

    /** [httpStatus] is the status the server answered the stream with, null when it did not answer one; never its address. */
    data class Failed(val error: PlaybackError, val httpStatus: Int? = null) : PlaybackState
}

/** Why playback failed, as the screens tell it apart. */
enum class PlaybackError {
    /** The engine cannot read the stream: the other engine may. */
    FORMAT,

    /** The stream cannot be reached or broke off. */
    NETWORK,

    /** The provider refused one more connection (403 or 509 at zapping). */
    LIMIT_REACHED,

    /** No decoder could play the stream on this device. */
    DECODER,

    /** The engine did not close the stream before it in time: it is left as it is, and the next stream has another. */
    STUCK,

    /** Too many engines are stuck in this process: libVLC is not tried again, the app is to be quit and opened again. */
    STUCK_FOR_GOOD,
}

/** An engine whose native part may stop answering: once it says so it is never given anything more, and a new one takes its place. */
interface CanBeStuck {
    val isStuck: Boolean

    /** Called, on the main thread, once the engine is stuck. */
    var onStuck: (() -> Unit)?
}

/** Says how many times the surface it was given has to be replaced by a new one, which the screen does by making a new view. */
interface SurfaceRenewal {
    val surfaceRenewals: StateFlow<Int>
}

/**
 * What came of the current item: the [bytes] received from its server, and the video [frames] rendered. Both only grow until the
 * next item.
 */
data class Delivered(val bytes: Long, val frames: Long) {
    companion object {
        val NOTHING = Delivered(0, 0)
    }
}

/** Width and height of the decoded picture, in pixels, its pixel aspect ratio applied. */
data class VideoSize(val width: Int, val height: Int)

/**
 * What comes out of the engine. [hasPicture] is false for a radio, and for a video this device has no decoder for:
 * nothing then replaces the last picture on the surface. [audioChannels] is null without sound, or when unknown. [hdr] is true when the
 * picture says it is of a high dynamic range, never guessed: false for an engine that cannot tell.
 */
data class StreamInfo(val hasPicture: Boolean, val audioChannels: Int?, val hdr: Boolean = false)

/** Subtitles as an engine decoded them, text or images, for the view that comes with it to draw. */
interface Subtitles {
    /** How far down the picture the highest of them starts, from 0 to 1, where the stream says it; null for the bottom, their usual place. */
    val top: Float?
}

enum class TrackKind { AUDIO, SUBTITLE }

/**
 * One audio or subtitle track; [language] is ISO 639 when the stream gives it. The engine may learn [sound] after the rest, once the track is
 * decoded: whether a track is another one is for [isSameAs] to say.
 */
data class PlaybackTrack(val id: String, val kind: TrackKind, val language: String?, val label: String?, val sound: TrackSound? = null) {
    /** Whether [other] is this very track, whatever is known of its sound by now. */
    fun isSameAs(other: PlaybackTrack?): Boolean = other != null && copy(sound = null) == other.copy(sound = null)
}

/** What is known of the sound of a track: each is null as long as nothing says it, never guessed. */
data class TrackSound(val channels: Int?, val format: SoundFormat?) {
    companion object {
        /** Null when nothing is known. */
        fun of(channels: Int?, format: SoundFormat?): TrackSound? = if (channels == null && format == null) null else TrackSound(channels, format)
    }
}

/** How a sound is encoded, under the name its owner gives it, the same in every language. A more precise one only where the stream says so. */
enum class SoundFormat(val title: String) {
    DOLBY_DIGITAL("Dolby Digital"),
    DOLBY_DIGITAL_PLUS("Dolby Digital+"),
    DOLBY_DIGITAL_PLUS_ATMOS("Dolby Digital+ Atmos"),
    DOLBY_TRUEHD("Dolby TrueHD"),
    DOLBY_TRUEHD_ATMOS("Dolby TrueHD Atmos"),
    DOLBY_AC4("Dolby AC-4"),
    DTS("DTS"),
    DTS_HD("DTS-HD"),
    DTS_EXPRESS("DTS Express"),
    DTS_X("DTS:X"),
    AAC("AAC"),
    MP2("MP2"),
    MP3("MP3"),
    OPUS("Opus"),
    VORBIS("Vorbis"),
    FLAC("FLAC"),
    ALAC("ALAC"),
    PCM("PCM"),
}
