package io.github.zimbrel.qorvel.tv.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * An engine for screen tests: synchronous, no decoder, driven by the test through [offerTracks],
 * [fail] and [positionMs]; it records what the screen asked for.
 */
class FakePlaybackEngine<S : Any> : PlaybackEngine<S> {
    private val mutableState = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    private val mutableTracks = MutableStateFlow<List<PlaybackTrack>>(emptyList())
    private val mutableVideoSize = MutableStateFlow<VideoSize?>(null)
    private val mutableStreamInfo = MutableStateFlow<StreamInfo?>(null)
    private val mutableSubtitles = MutableStateFlow<Subtitles?>(null)
    private var output: S? = null
    private var prepared = false
    private var released = false

    override val state: StateFlow<PlaybackState> = mutableState
    override val tracks: StateFlow<List<PlaybackTrack>> = mutableTracks
    private val mutablePlaying = MutableStateFlow<Map<TrackKind, PlaybackTrack>>(emptyMap())
    override val playing: StateFlow<Map<TrackKind, PlaybackTrack>> = mutablePlaying
    override val videoSize: StateFlow<VideoSize?> = mutableVideoSize

    override val streamInfo: StateFlow<StreamInfo?> = mutableStreamInfo

    override val subtitles: StateFlow<Subtitles?> = mutableSubtitles

    /**
     * Whether the engine plays as soon as it can: as Media3, [prepare] and [stop] leave it as the last [play] or
     * [pause] set it.
     */
    var playsWhenReady = false
        private set

    /** How many times an item was prepared. */
    var preparations = 0
        private set

    /** Set by the test to move playback along. */
    override var positionMs: Long = 0

    /** Set by the test, as the stream would tell it; null from [prepare] and [stop] on. */
    override var durationMs: Long? = null

    /** Set by the test, as the stream and its server would tell it; null from [prepare] and [stop] on. */
    override var isSeekable: Boolean? = null

    /** Where [seekTo] was asked to go, for the item last prepared. */
    val seeks: List<Long> get() = asked
    private val asked = mutableListOf<Long>()

    private var given = Delivered.NOTHING

    /**
     * While true, each read of [delivered] in [PlaybackState.Playing] finds a new picture and [FLOWING_BYTES] more, as a stream that plays
     * well; false, only what [deliver] gives.
     */
    var flowing = true

    override fun delivered(): Delivered {
        if (flowing && mutableState.value == PlaybackState.Playing) given = Delivered(given.bytes + FLOWING_BYTES, given.frames + 1)
        return given
    }

    /** When set, [prepare] refuses every item at once with this error, as Media3 does a type it has no module for. */
    var refusal: PlaybackError? = null

    /** The HTTP status [refusal] comes with. */
    var refusalStatus: Int? = null

    /** When set, nothing has come from the stream yet: as Media3, [play] and [pause] then leave the engine preparing. */
    var loading = false

    /** The item last prepared, kept through [stop]. */
    var item: PlaybackItem? = null
        private set

    /** The surface the engine draws on. */
    val surface: S? get() = output

    /** The track selected per kind, kept from one item to the next as Media3 does. */
    val selectedTracks: Map<TrackKind, PlaybackTrack> get() = selected
    private val selected = mutableMapOf<TrackKind, PlaybackTrack>()

    /** Whether the subtitles were turned off. */
    var subtitlesOff = false
        private set

    var preferredAudioLanguages: List<String> = emptyList()
        private set
    var preferredSubtitleLanguages: List<String>? = null
        private set

    override fun prepare(item: PlaybackItem) {
        checkAlive()
        this.item = item
        preparations++
        prepared = true
        positionMs = item.startMs
        durationMs = null
        isSeekable = null
        given = Delivered.NOTHING
        asked.clear()
        withdrawTracks()
        mutableVideoSize.value = null
        mutableStreamInfo.value = null
        mutableSubtitles.value = null
        mutableState.value = PlaybackState.Preparing
        refusal?.let { fail(it, refusalStatus) }
    }

    override fun play() {
        checkAlive()
        check(prepared) { "nothing prepared" }
        playsWhenReady = true
        mutableState.value = if (loading) PlaybackState.Preparing else PlaybackState.Playing
    }

    override fun pause() {
        checkAlive()
        check(prepared) { "nothing prepared" }
        playsWhenReady = false
        mutableState.value = if (loading) PlaybackState.Preparing else PlaybackState.Paused
    }

    override fun seekTo(positionMs: Long) {
        checkAlive()
        if (isSeekable != true) return
        asked += positionMs
        this.positionMs = positionMs
    }

    override fun stop() {
        checkAlive()
        prepared = false
        positionMs = 0
        durationMs = null
        isSeekable = null
        withdrawTracks()
        mutableVideoSize.value = null
        mutableStreamInfo.value = null
        mutableSubtitles.value = null
        mutableState.value = PlaybackState.Idle
    }

    override fun selectTrack(track: PlaybackTrack) {
        checkAlive()
        require(track in mutableTracks.value) { "track ${track.id} not offered" }
        selected[track.kind] = track
        if (track.kind == TrackKind.SUBTITLE) subtitlesOff = false
        choose()
    }

    override fun turnSubtitlesOff() {
        checkAlive()
        subtitlesOff = true
        selected.remove(TrackKind.SUBTITLE)
        choose()
    }

    override fun forgetChoices() {
        checkAlive()
        subtitlesOff = false
        selected.clear()
        choose()
    }

    private fun withdrawTracks() {
        mutablePlaying.value = emptyMap()
        mutableTracks.value = emptyList()
    }

    /** What was selected, if the stream has it, else the first in a language wanted; without one, the first sound and no subtitles. */
    private fun choose(list: List<PlaybackTrack> = mutableTracks.value) {
        val offered = list.groupBy { it.kind }
        fun wanted(kind: TrackKind, languages: List<String>): PlaybackTrack? {
            val own = offered[kind].orEmpty()
            return own.firstOrNull { it == selected[kind] } ?: languages.firstNotNullOfOrNull { language -> own.firstOrNull { it.language == language } }
        }
        mutablePlaying.value = buildMap {
            (wanted(TrackKind.AUDIO, preferredAudioLanguages) ?: offered[TrackKind.AUDIO]?.first())?.let { put(TrackKind.AUDIO, it) }
            wanted(TrackKind.SUBTITLE, preferredSubtitleLanguages.orEmpty())?.takeUnless { subtitlesOff }?.let { put(TrackKind.SUBTITLE, it) }
        }
    }

    override fun setPreferredLanguages(audio: List<String>, subtitles: List<String>?) {
        checkAlive()
        preferredAudioLanguages = audio.toList()
        preferredSubtitleLanguages = subtitles?.toList()
        choose()
    }

    /** Whether the sound is cut. */
    var isMuted = false
        private set

    override fun setMuted(isMuted: Boolean) {
        checkAlive()
        this.isMuted = isMuted
    }

    override fun setSurface(surface: S?) {
        checkAlive()
        output = surface
    }

    override fun release() {
        checkAlive()
        released = true
        prepared = false
        output = null
        withdrawTracks()
        mutableVideoSize.value = null
        mutableStreamInfo.value = null
        mutableSubtitles.value = null
        mutableState.value = PlaybackState.Idle
    }

    /** The tracks the stream turned out to have. */
    fun offerTracks(list: List<PlaybackTrack>) {
        checkAlive()
        choose(list)
        mutableTracks.value = list.toList()
    }

    /** The stream gave [bytes] more, and [frames] more pictures came out of the decoder. */
    fun deliver(bytes: Long = 0, frames: Long = 0) {
        checkAlive()
        given = Delivered(given.bytes + bytes, given.frames + frames)
    }

    /** The first picture came out of the decoder at [size]. */
    fun offerVideoSize(size: VideoSize) {
        checkAlive()
        mutableVideoSize.value = size
    }

    /** The tracks tell what the stream is made of. */
    fun describe(info: StreamInfo) {
        checkAlive()
        mutableStreamInfo.value = info
    }

    /** The chosen subtitle track has [now] to show. */
    fun subtitle(now: Subtitles) {
        checkAlive()
        mutableSubtitles.value = now
    }

    /** The engine runs out of data, then has some again ([play] or [pause] says it). */
    fun buffer() {
        checkAlive()
        mutableState.value = PlaybackState.Preparing
    }

    /** Another app takes the sound for a moment; [regain] gives it back. */
    fun hold() {
        checkAlive()
        check(playsWhenReady) { "nothing to hold" }
        mutableState.value = PlaybackState.Held
    }

    /** The other app is done: what was held goes on. */
    fun regain() {
        checkAlive()
        if (mutableState.value == PlaybackState.Held) mutableState.value = PlaybackState.Playing
    }

    /** The system pauses for good: the sound went to another app, or the headphones away. */
    fun interrupt() {
        checkAlive()
        playsWhenReady = false
        mutableState.value = PlaybackState.Interrupted
    }

    /** The stream comes to its end: nothing is prepared any more. */
    fun end() {
        checkAlive()
        prepared = false
        mutableState.value = PlaybackState.Idle
    }

    /** Playback fails with [error] and the [httpStatus] the server answered, as a real engine would report it. */
    fun fail(error: PlaybackError, httpStatus: Int? = null) {
        checkAlive()
        prepared = false
        mutableState.value = PlaybackState.Failed(error, httpStatus)
    }

    private fun checkAlive() = check(!released) { "engine released" }

    private companion object {
        /** About a second of a small video stream. */
        const val FLOWING_BYTES = 256L * 1024
    }
}
