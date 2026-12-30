package io.github.zimbrel.qorvel.tv.player.mpv

import io.github.zimbrel.qorvel.tv.player.Delivered
import io.github.zimbrel.qorvel.tv.player.EndsLater
import io.github.zimbrel.qorvel.tv.player.LocalStreams
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.Subtitles
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.TrackSound
import io.github.zimbrel.qorvel.tv.player.VideoSize
import java.net.URI
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The engine of the PC, over the libmpv of its system: one mpv player for its life. mpv never knows the address of a stream, which it reads
 * from [streams], where all it asks over HTTP goes, whatever a stream names; nothing opens before [play], and the connections of a stream are
 * closed before the next one is asked for. mpv itself is asked on a thread of the engine: what it frees, it frees a little after [stop] or
 * [release] returns, those connections before.
 *
 * mpv draws the subtitles in the picture: [subtitles] stays null, for the screen to add none.
 *
 * Creating one fails with a [MpvMissingException] or a [MpvFailedException] on a PC whose libmpv is missing, too old or broken.
 *
 * @param streams closed with the engine.
 * @param main runs what it is given on the one thread the engine is called on, in order: where the flows change.
 */
class MpvPlaybackEngine(
    private val streams: LocalStreams,
    private val main: Executor,
    coreFactory: (MpvCore.Listener) -> MpvCore = { NativeMpvCore(MpvLibrary.find(), OPTIONS, OBSERVED, it) },
) : PlaybackEngine<PictureOutput>, EndsLater {
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "mpv-engine").apply { isDaemon = true } }
    private val wanted = TracksWanted()

    private val mutableState = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    private val mutableTracks = MutableStateFlow<List<PlaybackTrack>>(emptyList())
    private val mutablePlaying = MutableStateFlow<Map<TrackKind, PlaybackTrack>>(emptyMap())
    private val mutableVideoSize = MutableStateFlow<VideoSize?>(null)
    private val mutableStreamInfo = MutableStateFlow<StreamInfo?>(null)

    override val state: StateFlow<PlaybackState> = mutableState
    override val tracks: StateFlow<List<PlaybackTrack>> = mutableTracks
    override val playing: StateFlow<Map<TrackKind, PlaybackTrack>> = mutablePlaying
    override val videoSize: StateFlow<VideoSize?> = mutableVideoSize
    override val streamInfo: StateFlow<StreamInfo?> = mutableStreamInfo
    override val subtitles: StateFlow<Subtitles?> = MutableStateFlow(null)

    /** The item prepared, null once it is stopped, over or failed. */
    private var current: Item? = null
    private var failure: PlaybackState.Failed? = null

    /** What [play] and [pause] asked. */
    private var isAsked = false
    private var isReleased = false

    /** What is given goes on counting for the item it came with, once it is over too. */
    private var counts = Counts()

    private class Counts {
        val bytes = AtomicLong()

        /** The pictures mpv had given before this item, null until it is the one it plays. */
        @Volatile var picturesBefore: Long? = null

        /** Those it had given once this item was left, null until then. */
        var picturesAfter: Long? = null
    }

    /** One item, from [prepare] on. */
    private class Item(val asked: PlaybackItem, val counts: Counts) {
        var isOpened = false

        /** [pause] was asked: until it opens, that is all there is to say of it. */
        var isPauseAsked = false
        var isStarted = false

        /** A picture of it played: mpv forgets its tracks before it says that it ended. */
        var isSeen = false

        /** mpv had left the sounds it found by the time they were known: nothing to be heard with. */
        var isUnheard = false

        /** Played out what it had loaded: more is awaited. */
        var isStarving = false
        var known: Known? = null
        var positionMs = asked.startMs

        /** Asked to go to [positionMs]: what mpv still tells of the place it left is not heard. */
        var isMoving = false
        var durationMs: Long? = null
        var isSeekable = false

        /** Why its server gives no more of it: told once mpv has played what it has. */
        var lost: PlaybackState.Failed? = null

        /** For the worker, which may come to it late. */
        @Volatile var isLeft = false
    }

    /** What mpv knows of a stream: its tracks, those of the sound by the id it plays, and what it makes of them. */
    private class Known(val tracks: List<PlaybackTrack>, val audioId: String?, val hasPicture: Boolean, val channels: Int?, val size: VideoSize?, val isHdr: Boolean)

    /** The items asked of mpv, by the number it gave them. Held while one is asked: what mpv says of it waits. */
    private val entries = HashMap<Long, Item>()

    /** The one mpv speaks of. On the thread of its events alone. */
    private var heard: Item? = null

    private val core: MpvCore = coreFactory(MpvCore.Listener(::hear))

    override val positionMs: Long get() = current?.positionMs ?: 0
    override val durationMs: Long? get() = current?.durationMs
    override val isSeekable: Boolean?
        get() = current?.takeIf { it.asked.isMovable && it.known != null && it.isStarted }?.let { it.isSeekable && it.durationMs != null && streams.givesParts != false }

    override fun delivered(): Delivered {
        val before = counts.picturesBefore ?: return Delivered(counts.bytes.get(), 0)
        return Delivered(counts.bytes.get(), (counts.picturesAfter ?: core.pictures) - before)
    }

    override fun prepare(item: PlaybackItem) {
        checkAlive()
        leave(null)
        mutableVideoSize.value = null
        counts = Counts()
        if (item.url.substringBefore(':').lowercase(Locale.ROOT) in READ) current = Item(item, counts)
        else failure = PlaybackState.Failed(PlaybackError.FORMAT)
        refreshState()
    }

    override fun play() {
        checkAlive()
        val item = checkNotNull(current) { "nothing prepared" }
        item.isPauseAsked = false
        isAsked = true
        if (item.isOpened) work(item) { set("pause", "no") } else open(item)
        refreshState()
    }

    override fun pause() {
        checkAlive()
        val item = checkNotNull(current) { "nothing prepared" }
        item.isPauseAsked = true
        isAsked = false
        if (item.isOpened) work(item) { set("pause", "yes") }
        refreshState()
    }

    override fun seekTo(positionMs: Long) {
        checkAlive()
        val item = current ?: return
        val lengthMs = item.durationMs ?: return
        if (isSeekable != true) return
        val to = positionMs.coerceIn(0, lengthMs)
        item.positionMs = to
        item.isMoving = true
        work(item) { if (!command("seek", seconds(to), "absolute")) about(item) { isMoving = false } }
        refreshState()
    }

    override fun stop() {
        checkAlive()
        mutableVideoSize.value = null
        leave(null)
        refreshState()
    }

    override fun selectTrack(track: PlaybackTrack) {
        checkAlive()
        require(track in mutableTracks.value) { "track ${track.id} not offered" }
        wanted.select(track)
        playWantedTracks()
    }

    override fun turnSubtitlesOff() {
        checkAlive()
        wanted.turnSubtitlesOff()
        playWantedTracks()
    }

    override fun forgetChoices() {
        checkAlive()
        wanted.forget()
        playWantedTracks()
    }

    /** A PC has no settings of captions to leave the [subtitles] to. */
    override fun setPreferredLanguages(audio: List<String>, subtitles: List<String>?) {
        checkAlive()
        wanted.want(audio, subtitles.orEmpty())
        playWantedTracks()
    }

    override fun setSurface(surface: PictureOutput?) {
        checkAlive()
        worker.execute { core.setOutput(surface) }
    }

    /** Of the player, whatever it plays: it is told once for all its streams. */
    override fun setMuted(isMuted: Boolean) {
        checkAlive()
        worker.execute { core.set("mute", if (isMuted) "yes" else "no") }
    }

    override fun release() {
        checkAlive()
        leave(null)
        isReleased = true
        streams.close()
        worker.execute(core::release)
        worker.shutdown()
        mutableVideoSize.value = null
        mutableState.value = PlaybackState.Idle
    }

    override fun awaitEnd(atMost: Duration): Boolean = worker.awaitTermination(atMost.inWholeMilliseconds, TimeUnit.MILLISECONDS)

    private fun checkAlive() = check(!isReleased) { "engine released" }

    /** Asks something of mpv about [item], unless it was left meanwhile. */
    private fun work(item: Item, action: MpvCore.() -> Unit) = worker.execute { if (!item.isLeft) core.action() }

    private fun tell(action: () -> Unit) = main.execute { if (!isReleased) action() }

    private fun open(item: Item) {
        item.isOpened = true
        val address = streams.serve(item.asked, item.counts.bytes) { failure -> tell { lose(item, failure) } }
        if (address == null) return leave(PlaybackState.Failed(PlaybackError.FORMAT))
        val audio = wanted.audioFirst()
        val subtitles = wanted.subtitlesFirst()
        work(item) {
            // They hold from one stream to the next: each is said again.
            set("pause", "no")
            set("aid", "auto")
            set("alang", audio.joinToString(","))
            set("slang", subtitles.joinToString(","))
            set("sid", if (subtitles.isEmpty()) "no" else "auto")
            set("start", if (item.asked.startMs > 0) seconds(item.asked.startMs) else "none")
            // Whatever mpv takes the stream for, and opens by itself then, is asked there too.
            set("http-proxy", "http://${URI(address).authority}")
            val isTaken = synchronized(entries) { open(address)?.also { entries[it] = item } != null }
            if (!isTaken) tell { fail(item, PlaybackState.Failed(PlaybackError.DECODER)) }
        }
    }

    /** On the thread of mpv's events: what it says is of the stream it started last. */
    private fun hear(event: MpvEvent) {
        if (event is MpvEvent.Started) {
            val item = synchronized(entries) { entries[event.entry].also { entries.keys.removeAll { it <= event.entry } } }
            heard = item
            item?.counts?.picturesBefore = core.pictures
            return
        }
        val item = heard ?: return
        if (item.isLeft) return
        when (event) {
            MpvEvent.Loaded, MpvEvent.Playing, MpvEvent.PictureChanged -> {
                val known = lookAt()
                about(item) { take(known, isPlaying = event == MpvEvent.Playing) }
            }
            is MpvEvent.Changed -> about(item) { take(event) }
            is MpvEvent.Ended -> {
                heard = null
                about(item) { end(event) }
            }
            is MpvEvent.Started -> Unit
        }
    }

    private fun about(item: Item, action: Item.() -> Unit) = tell {
        if (item === current) {
            item.action()
            refreshState()
        }
    }

    private fun lookAt(): Known {
        val tracks = mutableListOf<PlaybackTrack>()
        var audioId: String? = null
        var hasPicture = false
        var channels: Int? = null
        for (index in 0 until (core.get("track-list/count")?.toIntOrNull() ?: 0)) {
            fun of(name: String) = core.get("track-list/$index/$name")
            val kind = when (of("type")) {
                "audio" -> TrackKind.AUDIO
                "sub" -> TrackKind.SUBTITLE
                else -> {
                    // The cover of a radio is no picture.
                    if (of("albumart") != "yes") hasPicture = true
                    continue
                }
            }
            val track = PlaybackTrack(
                "${kind.name.lowercase()}:${of("id")}", kind, normalLanguage(of("lang")), of("title"),
                if (kind == TrackKind.AUDIO) TrackSound.of(of("demux-channel-count")?.toIntOrNull()?.takeIf { it > 0 }, soundFormat(of("codec"), of("codec-profile"))) else null,
            )
            tracks += track
            if (kind == TrackKind.AUDIO && of("selected") == "yes") {
                audioId = track.id
                channels = of("demux-channel-count")?.toIntOrNull()
            }
        }
        val width = core.get("dwidth")?.toIntOrNull()
        val height = core.get("dheight")?.toIntOrNull()
        return Known(
            tracks, audioId, hasPicture, core.get("audio-params/channel-count")?.toIntOrNull() ?: channels,
            if (width != null && height != null && width > 0 && height > 0) VideoSize(width, height) else null,
            isHdr = core.get("video-params/gamma") in HDR,
        )
    }

    private fun Item.take(known: Known, isPlaying: Boolean) {
        if (this.known == null) isUnheard = known.audioId == null && known.tracks.any { it.kind == TrackKind.AUDIO }
        this.known = known
        if (isPlaying) {
            isStarted = true
            isMoving = false
        }
        if (isStarted) known.size?.let { mutableVideoSize.value = it }
        if (isStarted && known.hasPicture) isSeen = true
        playWantedTracks()
    }

    private fun Item.take(change: MpvEvent.Changed) {
        when (change.property) {
            POSITION -> if (!isMoving) change.value?.milliseconds()?.let { positionMs = it.coerceAtLeast(if (isStarted) 0 else asked.startMs) }
            DURATION -> durationMs = change.value?.milliseconds()?.takeIf { it > 0 }
            SEEKABLE -> isSeekable = change.value == "yes"
            STARVING -> isStarving = change.value == "yes"
        }
    }

    /** Offers the tracks known, and has those wanted among them play. */
    private fun playWantedTracks() {
        val item = current ?: return
        val known = item.known ?: return
        val audio = wanted.audioAmong(known.tracks, known.audioId)
        val subtitle = wanted.subtitleAmong(known.tracks)
        val before = mutablePlaying.value
        val now = listOfNotNull(audio, subtitle).associateBy { it.kind }
        // A sound opened again is a silence: asked for only where another plays. One that has no output would be waited for at the end of the picture.
        val playing = before[TrackKind.AUDIO]?.id ?: known.audioId
        if (audio != null && audio.id != playing && !(playing == null && item.isUnheard)) work(item) { set("aid", audio.number) }
        if (before.isEmpty() || before[TrackKind.SUBTITLE]?.id != subtitle?.id) work(item) { set("sid", subtitle?.number ?: "no") }
        mutablePlaying.value = now
        mutableTracks.value = known.tracks
        mutableStreamInfo.value = StreamInfo(known.hasPicture, known.channels, known.isHdr)
    }

    private val PlaybackTrack.number get() = id.substringAfter(':')

    private fun Item.end(event: MpvEvent.Ended) {
        val failure = when (event.reason) {
            // Over before it began: mpv found nothing it can play.
            EndReason.FINISHED -> if (isStarted) null else PlaybackState.Failed(PlaybackError.FORMAT)
            EndReason.STOPPED -> null
            EndReason.FAILED -> when {
                // The picture played to its end, on a PC that has nothing to be heard with: mpv says so only then.
                event.error == NO_SOUND_OUTPUT && isSeen -> null
                event.error in OUTPUT_ERRORS -> PlaybackState.Failed(PlaybackError.DECODER)
                else -> PlaybackState.Failed(PlaybackError.FORMAT)
            }
            // A list of other addresses: mpv would open them itself.
            EndReason.REPLACED_BY_ITS_LIST -> PlaybackState.Failed(PlaybackError.FORMAT)
        }
        leave(lost ?: failure)
    }

    /**
     * Nothing more comes of the item. Broken off on the way, it plays what came of it first, as with the other engines. A list whose segments
     * come no more may never end by itself: it is over once nothing more of it plays, a pause apart.
     */
    private fun lose(item: Item, failure: PlaybackState.Failed) {
        if (item !== current) return
        if (failure != PlaybackState.Failed(PlaybackError.NETWORK) || item.counts.bytes.get() == 0L) return fail(item, failure)
        item.lost = failure
        awaitEnd(item, failure, item.positionMs, stillMs = 0)
    }

    private fun awaitEnd(item: Item, failure: PlaybackState.Failed, seenMs: Long, stillMs: Long) {
        worker.schedule({
            tell {
                val now = item.positionMs
                when {
                    item !== current -> Unit
                    !isAsked || now != seenMs -> awaitEnd(item, failure, now, stillMs = 0)
                    stillMs + REST_STEP_MS >= LONGEST_STILL_MS -> fail(item, failure)
                    else -> awaitEnd(item, failure, now, stillMs + REST_STEP_MS)
                }
            }
        }, REST_STEP_MS, TimeUnit.MILLISECONDS)
    }

    private fun fail(item: Item, failure: PlaybackState.Failed) {
        if (item !== current) return
        leave(failure)
        refreshState()
    }

    /** The item is over, for [failure] or without one: its connections are closed, then mpv stops. */
    private fun leave(failure: PlaybackState.Failed?) {
        this.failure = failure
        isAsked = false
        mutableTracks.value = emptyList()
        mutablePlaying.value = emptyMap()
        mutableStreamInfo.value = null
        val item = current ?: return
        current = null
        item.isLeft = true
        item.counts.picturesAfter = core.pictures
        streams.leave()
        if (item.isOpened) worker.execute { core.command("stop") }
    }

    private fun refreshState() {
        val item = current
        mutableState.value = when {
            item == null -> failure ?: PlaybackState.Idle
            !item.isOpened -> if (item.isPauseAsked) PlaybackState.Paused else PlaybackState.Preparing
            !item.isStarted || item.known == null || item.isStarving || item.isMoving -> PlaybackState.Preparing
            isAsked -> PlaybackState.Playing
            else -> PlaybackState.Paused
        }
    }

    companion object {
        private const val POSITION = "time-pos"
        private const val DURATION = "duration"
        private const val SEEKABLE = "seekable"
        private const val STARVING = "paused-for-cache"

        /** What mpv is to tell as it changes. */
        val OBSERVED: List<String> = listOf(POSITION, DURATION, SEEKABLE, STARVING)

        /** The protocols of FFmpeg that mpv may use: those of a list of segments, encrypted or not, from the relay. */
        private const val SPOKEN = "protocol_whitelist=\"http,tcp,crypto,data\""

        /** The decoder has to give its picture back to the memory; the colours are converted the fastest way there is. */
        val OPTIONS: Map<String, String> = mapOf(
            "vo" to NativeMpvCore.MEMORY_OUTPUT,
            "hwdec" to "auto-copy",
            "sws-fast" to "yes",
            "sws-allow-zimg" to "yes",
            "zimg-fast" to "yes",
            // The addresses of the relay need not end as those of a segment: FFmpeg would refuse them.
            // One connection at a time: FFmpeg otherwise asks for a segment before it is done with the one before.
            // It speaks to the relay alone, which has no TLS: a file that names an address of another kind leads it nowhere.
            "demuxer-lavf-o" to "extension_picky=0,http_multiple=0,$SPOKEN",
            "stream-lavf-o" to SPOKEN,
            // The streams come from this computer: no proxy, whatever `http_proxy` says. FFmpeg passes over one that is no address, but takes
            // that of the environment for want of any. The first stream puts the relay in its place.
            "http-proxy" to "none",
        )

        private val READ = setOf("http", "https")
        private val HDR = setOf("pq", "hlg")

        private const val NO_SOUND_OUTPUT = -14
        private const val NO_PICTURE_OUTPUT = -15
        private val OUTPUT_ERRORS = setOf(NO_SOUND_OUTPUT, NO_PICTURE_OUTPUT)

        /** Less than what a live is said to stall after. */
        private const val LONGEST_STILL_MS = 5_000L
        private const val REST_STEP_MS = 500L
        private const val MS_PER_SECOND = 1_000

        private fun seconds(ms: Long): String = "${ms / MS_PER_SECOND}.${(ms % MS_PER_SECOND).toString().padStart(3, '0')}"

        private fun String.milliseconds(): Long? = toDoubleOrNull()?.let { (it * MS_PER_SECOND).toLong() }
    }
}
