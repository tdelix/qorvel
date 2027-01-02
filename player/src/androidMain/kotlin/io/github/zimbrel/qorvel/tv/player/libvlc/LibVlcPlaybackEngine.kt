package io.github.zimbrel.qorvel.tv.player.libvlc

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.accessibility.CaptioningManager
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioBecomingNoisyManager
import androidx.media3.common.audio.AudioFocusManager
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import io.github.zimbrel.qorvel.tv.player.CanBeStuck
import io.github.zimbrel.qorvel.tv.player.Delivered
import io.github.zimbrel.qorvel.tv.player.FreesSurfaceLater
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.Subtitles
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.TrackSound
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.player.relay.StreamRelay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * The libVLC engine, for what Media3 cannot read: one libVLC player for the engine's life. What comes over HTTP comes through a
 * [StreamRelay], under the same rules as the streams of Media3. The other protocols it knows (RTSP, RTP, UDP, RTMP, MMS) are read by
 * libVLC with a network of its own: they wait for their turn at the gate as well, but carry no header of the channel, and their failures
 * have no status. Called on the main thread; libVLC itself works on a thread of the engine, as it waits for its own to stop: what it frees
 * is freed a little after [stop] or [release] returns, the connections to the servers before. The surface is let go of in between: the main
 * thread waits for it for a moment, no more.
 *
 * Nothing opens before [play]. A stream libVLC has no decoder for is told as one it cannot read: it does not tell them apart.
 *
 * @param defaultUserAgent sent when the item has no `User-Agent` of its own (the shared client's).
 * @param gate shared by every engine of the app: no stream of one opens beside one of another.
 */
@OptIn(UnstableApi::class)
class LibVlcPlaybackEngine(
    context: Context,
    okHttp: OkHttpClient,
    private val defaultUserAgent: String,
    private val gate: StreamGate = StreamGate(),
    private val stuckAfterMs: Long = STUCK_AFTER_MS,
    coreFactory: (VlcCore.Listener) -> VlcCore,
) : PlaybackEngine<Surface>, FreesSurfaceLater, CanBeStuck {
    override var isStuck = false
        private set
    override var onStuck: (() -> Unit)? = null

    constructor(context: Context, okHttp: OkHttpClient, defaultUserAgent: String, gate: StreamGate = StreamGate()) :
        this(context, okHttp, defaultUserAgent, gate, STUCK_AFTER_MS, { LibVlcCore(context, defaultUserAgent, it) })

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "vlc-engine").apply { isDaemon = true } }
    private val relay = StreamRelay(okHttp, defaultUserAgent, gate)
    private val captions: CaptioningManager? = context.getSystemService()
    private val choices = TrackChoices { captions?.takeIf { it.isEnabled }?.locale?.toLanguageTag().let(::listOfNotNull) }

    private val mutableState = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    private val mutableTracks = MutableStateFlow<List<PlaybackTrack>>(emptyList())
    private val mutablePlaying = MutableStateFlow<Map<TrackKind, PlaybackTrack>>(emptyMap())
    private val mutableVideoSize = MutableStateFlow<VideoSize?>(null)
    private val mutableStreamInfo = MutableStateFlow<StreamInfo?>(null)
    private val mutableSubtitles = MutableStateFlow<Subtitles?>(null)

    override val state: StateFlow<PlaybackState> = mutableState
    override val tracks: StateFlow<List<PlaybackTrack>> = mutableTracks
    override val playing: StateFlow<Map<TrackKind, PlaybackTrack>> = mutablePlaying
    override val videoSize: StateFlow<VideoSize?> = mutableVideoSize
    override val streamInfo: StateFlow<StreamInfo?> = mutableStreamInfo
    override val subtitles: StateFlow<Subtitles?> = mutableSubtitles

    /** The item prepared, null once it is stopped, over or failed. */
    private var current: Item? = null
    private var failure: PlaybackState.Failed? = null

    /** What [play] and [pause] asked, and what the system makes of it. */
    private var asked = false
    private var held = false
    private var interrupted = false
    private var volume = FULL_VOLUME
    private var released = false

    private var surface: Surface? = null

    /** Opens once the last item left is closed. libVLC keeps its lock until then: whoever changes its surface meanwhile waits as long. */
    private var closing: CountDownLatch? = null

    /** libVLC does not have [surface] yet, or still has the one before: it will as soon as it has closed. */
    private var isSurfaceLate = false

    /** What is given goes on counting for the item it came with. */
    private var counts = Counts()

    // On the worker alone.
    private var isOpen = false
    private var turnTaken: Long? = null

    /** Whether the worker waits for the turn of a stream, which is not libVLC's doing. */
    @Volatile private var isWaitingTurn = false

    /** Whether this engine is counted among those left stuck in the process, until what it waited for comes back. */
    @Volatile private var isCounted = false

    /** [turnTaken], for the main thread: the turn of a stream libVLC reads by itself, which a stop that never returns keeps. */
    @Volatile private var directTurn: Long? = null

    private class Counts {
        val bytes = AtomicLong()
        val pictures = AtomicLong()
        val isRead = AtomicBoolean()
    }

    /** One item, from [prepare] on. */
    private inner class Item(val asked: PlaybackItem, val isRelayed: Boolean) {
        /** [pause] was asked: until it opens, that is all there is to say of it. */
        var isPauseAsked = false

        /** Asked of libVLC: the rest is what it tells. */
        var isOpened = false

        /** What libVLC says is of this item, no more of the one before. */
        var isHeard = false
        var isStarted = false
        var isBuffered = false
        var isShown = false

        /** What libVLC does, once started. */
        var isRunning = true
        var positionMs = asked.startMs

        /** What libVLC says of the length, 0 or less while it does not know. */
        var lengthMs = 0L

        /** What libVLC says it can move in: a file its server gives in parts, a list. */
        var isSeekable = false

        /** Where it was when it was asked to go to [positionMs], null once it is there. */
        private var leftMs: Long? = null

        /** Why its server gives no more of it: told once libVLC has played what it has. */
        var lost: PlaybackState.Failed? = null
        var known: VlcTracks? = null
        var isPublished = false

        /** The looks at its tracks that time brought, not those libVLC's events did: they measure what was waited. */
        var looks = 0
        var isLookAwaited = false

        /** For the worker, which may come to it late. */
        @Volatile var isLeft = false

        fun leaveFor(ms: Long) {
            leftMs = positionMs
            positionMs = ms
        }

        /** What libVLC still tells of the place it left is not heard. */
        fun tellTime(ms: Long) {
            val left = leftMs
            if (left != null && abs(ms - left) < abs(ms - positionMs)) return
            leftMs = null
            positionMs = ms
        }
    }

    private val focus = AudioFocusManager(
        context, Looper.getMainLooper(),
        object : AudioFocusManager.PlayerControl {
            override fun setVolumeMultiplier(volumeMultiplier: Float) {
                volume = volumeMultiplier
                if (current?.isStarted == true) work { setVolume(volumeMultiplier) }
            }

            override fun executePlayerCommand(playerCommand: Int) {
                if (asked) follow(playerCommand)
            }
        },
    )
    private val headphones = AudioBecomingNoisyManager(
        context, Looper.getMainLooper(), Looper.getMainLooper(),
        { if (asked) follow(AudioFocusManager.PLAYER_COMMAND_DO_NOT_PLAY) }, Clock.DEFAULT,
    )

    private val listener = object : VlcCore.Listener {
        /** Runs [action] when libVLC speaks of the current item. */
        private fun heard(action: Item.() -> Unit) {
            val item = current?.takeIf { it.isHeard } ?: return
            item.action()
            refreshState()
        }

        override fun onPlaying(): Unit = heard {
            if (isStarted) return@heard
            isStarted = true
            // Another output opened with the stream, at full volume.
            val lowered = volume
            if (lowered != FULL_VOLUME) work { setVolume(lowered) }
            lookAtTracks(this)
            runAsWanted()
        }

        override fun onBuffering(percent: Float): Unit = heard { isBuffered = percent >= FULL_BUFFER }

        override fun onTime(positionMs: Long): Unit = heard { tellTime(positionMs.coerceAtLeast(0)) }

        override fun onLength(durationMs: Long): Unit = heard { lengthMs = durationMs }

        override fun onSeekable(isSeekable: Boolean): Unit = heard { this.isSeekable = isSeekable }

        // Over before it began: libVLC found nothing it can play, or a list of other addresses.
        override fun onEnded(): Unit = heard { leave(lost ?: if (isStarted) null else PlaybackState.Failed(PlaybackError.FORMAT)) }

        // What the relay could not read, it told before.
        override fun onError(): Unit = heard { leave(lost ?: PlaybackState.Failed(if (isRelayed) PlaybackError.FORMAT else PlaybackError.NETWORK)) }

        override fun onTracksChanged(): Unit = heard { if (isStarted) lookAtTracks(this) }

        override fun onPicture(): Unit = heard {
            isShown = true
            if (isStarted) lookAtTracks(this)
        }

        override fun onPictureSize(size: VideoSize): Unit = heard { mutableVideoSize.value = size }

        override fun onSubtitles(subtitles: Subtitles): Unit = heard {
            if (TrackKind.SUBTITLE in mutablePlaying.value) mutableSubtitles.value = subtitles
        }
    }
    private val core = coreFactory(listener)

    init {
        focus.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build())
    }

    override val positionMs: Long get() = current?.positionMs ?: 0

    override val durationMs: Long? get() = current?.lengthMs?.takeIf { it > 0 }

    override val isSeekable: Boolean?
        get() = current?.takeIf { it.asked.isMovable && it.isPublished }?.let { it.isSeekable && it.lengthMs > 0 && !it.isWithoutParts() }

    /** libVLC may take a file for one to move in that its server gives whole: the relay knows what the server said. */
    private fun Item.isWithoutParts() = isRelayed && relay.givesParts == false

    /** libVLC counts the pictures: asked for on its thread, they are those of the call before. */
    override fun delivered(): Delivered {
        val item = current
        val counts = counts
        if (item?.isStarted == true && counts.isRead.compareAndSet(false, true)) work {
            if (!item.isLeft) delivered().let { given ->
                counts.pictures.set(given.pictures)
                if (!item.isRelayed) counts.bytes.set(given.bytes)
            }
            counts.isRead.set(false)
        }
        return Delivered(counts.bytes.get(), counts.pictures.get())
    }

    override fun prepare(item: PlaybackItem) {
        checkAlive()
        if (isStuck) return
        leaveCurrent()
        failure = null
        asked = false
        held = false
        interrupted = false
        mutableVideoSize.value = null
        counts = Counts()
        val scheme = item.url.toUri().scheme?.lowercase()
        if (scheme in RELAYED || scheme in READ_BY_LIBVLC) current = Item(item, isRelayed = scheme in RELAYED)
        else failure = PlaybackState.Failed(PlaybackError.FORMAT)
        refreshState()
    }

    override fun play() {
        checkAlive()
        if (isStuck) return
        checkNotNull(current) { "nothing prepared" }.isPauseAsked = false
        asked = true
        interrupted = false
        headphones.setEnabled(true)
        follow(focus.updateAudioFocus(true, Player.STATE_READY))
    }

    override fun pause() {
        checkAlive()
        if (isStuck) return
        checkNotNull(current) { "nothing prepared" }.isPauseAsked = true
        asked = false
        interrupted = false
        focus.updateAudioFocus(false, Player.STATE_READY)
        runAsWanted()
        refreshState()
    }

    override fun seekTo(positionMs: Long) {
        checkAlive()
        val item = current ?: return
        if (isSeekable != true) return
        val to = positionMs.coerceIn(0, item.lengthMs)
        item.leaveFor(to)
        work { if (!item.isLeft) seekTo(to) }
        refreshState()
    }

    override fun stop() {
        checkAlive()
        if (isStuck) return
        failure = null
        mutableVideoSize.value = null
        leave(null)
        refreshState()
    }

    override fun selectTrack(track: PlaybackTrack) {
        checkAlive()
        require(track in mutableTracks.value) { "track ${track.id} not offered" }
        choices.select(track)
        playChosenTracks()
    }

    override fun turnSubtitlesOff() {
        checkAlive()
        choices.turnSubtitlesOff()
        playChosenTracks()
    }

    override fun forgetChoices() {
        checkAlive()
        choices.forget()
        playChosenTracks()
    }

    override fun setPreferredLanguages(audio: List<String>, subtitles: List<String>?) {
        checkAlive()
        choices.want(audio, subtitles)
        playChosenTracks()
    }

    override fun setSurface(surface: Surface?) {
        checkAlive()
        this.surface = surface
        // Its thread is lost with what libVLC holds of the surface: nothing is waited for, nothing given.
        if (isStuck) return
        // Taken back, it is destroyed next: libVLC is given a moment to stop drawing on it.
        isSurfaceLate = !awaitClosed(if (surface == null) LONGEST_HOLD_MS else 0)
        if (!isSurfaceLate) giveSurface()
    }

    private fun awaitClosed(ms: Long): Boolean = closing?.await(ms, TimeUnit.MILLISECONDS) != false

    private fun giveSurface() {
        core.setSurface(surface)
        if (surface != null && current?.isOpened == true) work { showPicture() }
    }

    /** Its worker closes one stream after the other: past those asked for until now, nothing is open. */
    override fun whenSurfaceFree(then: () -> Unit) = worker.execute { main.post(then) }

    override fun release() {
        checkAlive()
        released = true
        leave(null)
        relay.close()
        focus.release()
        // The surface goes with libVLC. The screen destroys it next, as when it takes it back. Once it has stopped, its views are let go of
        // by the main thread, which libVLC would otherwise find in the middle of a call.
        work {
            detachViews()
            release()
        }
        worker.shutdown()
        if (surface != null && !isStuck) awaitClosed(LONGEST_HOLD_MS)
        surface = null
        mutableVideoSize.value = null
        mutableState.value = PlaybackState.Idle
    }

    /** Obeys what the sound allows: the system lends it to another app for a moment, or takes it for good. */
    private fun follow(command: Int) {
        when (command) {
            AudioFocusManager.PLAYER_COMMAND_DO_NOT_PLAY -> interrupted = true
            AudioFocusManager.PLAYER_COMMAND_WAIT_FOR_CALLBACK -> held = true
            // Nothing goes on by itself after an interruption: play() alone ends it.
            else -> held = false
        }
        runAsWanted()
        refreshState()
    }

    /** Opens, pauses or resumes the item as [play], [pause] and the system want it now. */
    private fun runAsWanted() {
        val item = current ?: return
        val wanted = asked && !held && !interrupted
        when {
            !item.isOpened -> if (wanted) open(item)
            // libVLC would stop a stream paused while it opens: it is once it plays.
            !item.isStarted || item.isRunning == wanted -> Unit
            else -> {
                item.isRunning = wanted
                work { if (!item.isLeft) if (wanted) resume() else pause() }
            }
        }
    }

    private fun open(item: Item) {
        item.isOpened = true
        val ticket = gate.ticket()
        val address = if (!item.isRelayed) item.asked.url else {
            val counted = counts.bytes
            relay.serve(item.asked, ticket, counted) { failure -> main.post { lose(item, failure) } }
        }
        if (address == null) return leave(PlaybackState.Failed(PlaybackError.FORMAT))
        // The stream opens at its start: libVLC asks the server for it at once, as it does not for a seek after it opened.
        val options = listOfNotNull(
            languagesOption("audio", choices.soundFirst()),
            languagesOption("sub", choices.subtitlesFirst()),
            item.asked.startMs.takeIf { it > 0 }?.let { ":start-time=${it / MS_PER_SECOND}.${(it % MS_PER_SECOND).toString().padStart(3, '0')}" },
        )
        worker.execute {
            close()
            if (item.isLeft) return@execute
            // After all that libVLC said of the stream before.
            main.post { item.isHeard = true }
            try {
                if (!item.isRelayed) takeTurn(item.asked.url, ticket)
                // Left while it waited: the turn goes back with the closing that follows.
                if (item.isLeft) return@execute
                isOpen = true
                core.open(address, options)
            } catch (_: IOException) {
                main.post { fail(item, PlaybackState.Failed(PlaybackError.NETWORK)) }
            } catch (e: RuntimeException) {
                Log.w(LOG_TAG, "libVLC does not start: ${e.javaClass.simpleName}")
                main.post { fail(item, PlaybackState.Failed(PlaybackError.DECODER)) }
            }
        }
    }

    private fun languagesOption(of: String, languages: List<String>): String? =
        languages.map { it.substringBefore('-') }.distinct().takeIf { it.isNotEmpty() }?.joinToString(",", prefix = ":$of-language=")

    /** Waits for the turn of a stream libVLC asks by itself, as the relay does for the others. */
    private fun takeTurn(url: String, ticket: Long) {
        isWaitingTurn = true
        try {
            gate.enter(ticket)
            turnTaken = ticket
            directTurn = ticket
            val place = url.toUri()
            place.host?.let { host -> runBlocking { gate.pacer.spaced(host, place.port) } }
        } finally {
            isWaitingTurn = false
        }
    }

    /** Closes what libVLC has open. On the worker. */
    private fun close() {
        if (isOpen) core.stop()
        isOpen = false
        turnTaken?.let(gate::leave)
        turnTaken = null
        directTurn = null
    }

    private fun work(action: VlcCore.() -> Unit): Unit = worker.execute { core.action() }

    /**
     * Nothing more comes of the item. Broken off on the way, it plays to the end of what came of it first, as Media3 does: a server may give
     * seconds of it at once, even before libVLC starts. A list whose segments come no more may never end by itself: it is over once nothing
     * more of it plays, a pause apart.
     */
    private fun lose(item: Item, failure: PlaybackState.Failed) {
        if (item !== current) return
        if (failure != PlaybackState.Failed(PlaybackError.NETWORK) || counts.bytes.get() == 0L) return fail(item, failure)
        item.lost = failure
        awaitEnd(item, failure, item.positionMs, stillMs = 0)
    }

    /** [stillMs] is how long the item has stayed at [seenMs]. */
    private fun awaitEnd(item: Item, failure: PlaybackState.Failed, seenMs: Long, stillMs: Long) {
        main.postDelayed({
            val now = item.positionMs
            when {
                item !== current -> Unit
                !item.isRunning || now != seenMs -> awaitEnd(item, failure, now, stillMs = 0)
                stillMs + REST_STEP_MS >= LONGEST_STILL_MS -> fail(item, failure)
                else -> awaitEnd(item, failure, now, stillMs + REST_STEP_MS)
            }
        }, REST_STEP_MS)
    }

    private fun fail(item: Item, failure: PlaybackState.Failed) {
        if (item !== current) return
        leave(failure)
        refreshState()
    }

    /** The item is over, for [failure] or by itself: the sound goes back, or another app would wait for it. */
    private fun leave(failure: PlaybackState.Failed?) {
        if (failure != null) Log.w(LOG_TAG, "libVLC playback failed: ${failure.error}${failure.httpStatus?.let { " HTTP $it" }.orEmpty()}")
        this.failure = failure
        leaveCurrent()
        asked = false
        held = false
        interrupted = false
        headphones.setEnabled(false)
        focus.updateAudioFocus(false, Player.STATE_IDLE)
    }

    /** Nothing of the item opens a connection any more, and those to its server are closed; the one of libVLC is once it has stopped. */
    private fun leaveCurrent() {
        mutableTracks.value = emptyList()
        mutablePlaying.value = emptyMap()
        mutableStreamInfo.value = null
        mutableSubtitles.value = null
        val item = current ?: return
        current = null
        item.isLeft = true
        val left = relay.leave()
        // Of a stream libVLC reads by itself, it would tell the server, and wait for its answer for good.
        if (item.isRelayed) work { if (isOpen) silence(LONGEST_PAUSE_MS) }
        val closed = CountDownLatch(1)
        closing = closed
        worker.execute {
            try {
                close()
            } finally {
                try {
                    left.close()
                } finally {
                    // With the mark of [becomeStuck], under one lock: the engine is counted before the stop returned, or not at all.
                    // Whatever the closing throws: the surface is never waited for without an end.
                    synchronized(counting) {
                        closed.countDown()
                        // What was waited for came back after all: the engine is not lost.
                        if (isCounted) {
                            isCounted = false
                            gate.stuckEngineGone()
                        }
                    }
                }
            }
            main.post { if (closing === closed) afterClosing() }
        }
        watch(closed)
    }

    /** What the mark of a stuck engine and the return of its stop are done under, so that one of them sees the other. */
    private val counting = Any()

    /**
     * What libVLC is asked for (an open, a stop) does not return within [stuckAfterMs] of the stream being left: the engine is stuck. The time a
     * stream waits for the turn of another is not libVLC's, and is not counted.
     */
    private fun watch(closed: CountDownLatch) {
        main.postDelayed({
            if (closed.count > 0L) if (isWaitingTurn) watch(closed) else becomeStuck(closed)
        }, stuckAfterMs)
    }

    /**
     * The stop of libVLC did not return: it may not, ever (the native stop of an emulator). Its thread cannot be taken back, so the engine is left
     * as it is: it takes nothing more, and the next stream is read by another. The connections of the relay to the server were closed before the stop,
     * and those to libVLC, which waited for it, by the relay itself soon after; the turn of a stream libVLC reads by itself is not given back, as
     * nobody knows its connection closed.
     */
    private fun becomeStuck(closed: CountDownLatch) {
        if (isStuck) return
        synchronized(counting) {
            // The stop came back while this was posted: nothing is stuck, and what followed it is on its way.
            if (closed.count == 0L) return
            isStuck = true
            gate.noteStuckEngine()
            isCounted = true
        }
        // Whoever still looks at the engine or not: the connection it may hold is known only to the process.
        directTurn?.let(gate::holdUnknown)
        if (released) return
        // What waited behind the stop opens nothing if the stop returns at last: it is left, and the connections of its relay are closed.
        current?.isLeft = true
        // Those to libVLC too: a stream it opened just now, its stop back at the last moment, is not worth the wait of the relay.
        relay.leave().close()
        current = null
        asked = false
        held = false
        interrupted = false
        failure = PlaybackState.Failed(PlaybackError.STUCK)
        mutableTracks.value = emptyList()
        mutablePlaying.value = emptyMap()
        mutableStreamInfo.value = null
        mutableSubtitles.value = null
        headphones.setEnabled(false)
        focus.updateAudioFocus(false, Player.STATE_IDLE)
        refreshState()
        // Whatever was opened between the stop that came back and the mark above is closed too, in whichever order they came.
        worker.execute { close() }
        onStuck?.invoke()
    }

    private fun afterClosing() {
        closing = null
        if (!isSurfaceLate || released || isStuck) return
        isSurfaceLate = false
        giveSurface()
    }

    private fun lookAtTracks(item: Item): Unit = work {
        if (item.isLeft) return@work
        val found = tracks()
        main.post { if (item === current) take(item, found) }
    }

    /** The channels of a sound and the size of a picture are known once decoded, which libVLC does not tell: they are looked at again for a while. */
    private fun take(item: Item, found: VlcTracks) {
        item.known = found
        val offered = found.offered()
        val sound = choices.audioAmong(offered.values.toList(), found.audio.soundId())
        val size = found.all.firstNotNullOfOrNull { it.size }
        if (item.isShown && mutableVideoSize.value == null) mutableVideoSize.value = size
        val isKnown = found.all.isNotEmpty() && (!item.isShown || size != null) && offered.entries.any { it.value == sound && it.key.channels > 0 }
        if (!isKnown && item.looks < MOST_LOOKS) {
            lookAgainLater(item)
            if (!item.isPublished && item.looks < LOOKS_BEFORE_PLAYING) return
        }
        item.isPublished = true
        playChosenTracks()
        refreshState()
    }

    /** One look awaited at a time, however many events come meanwhile. */
    private fun lookAgainLater(item: Item) {
        if (item.isLookAwaited) return
        item.isLookAwaited = true
        main.postDelayed({
            item.isLookAwaited = false
            // libVLC decodes nothing until its buffer is full.
            if (item.isBuffered) item.looks++
            if (item === current) lookAtTracks(item)
        }, LOOK_EVERY_MS)
    }

    /** Offers the tracks known, and has those chosen among them play. */
    private fun playChosenTracks() {
        val item = current?.takeIf { it.isPublished } ?: return
        val found = item.known ?: return
        val offered = found.offered()
        val tracks = offered.values.toList()
        val audio = choices.audioAmong(tracks, found.audio.soundId())
        val subtitle = choices.subtitleAmong(tracks)
        val audioTrack = offered.entries.firstOrNull { it.value == audio }?.key
        // libVLC changes its own sound as an HLS stream starts: held to the one it leaves, it may never show the picture.
        val isAudioWanted = choices.audioWanted(tracks) != null
        val subtitleId = offered.entries.firstOrNull { it.value == subtitle }?.key?.id ?: VlcCore.NO_TRACK
        work {
            if (item.isLeft) return@work
            val now = tracks()
            if (isAudioWanted && audioTrack != null && now.audio != audioTrack.id) selectAudio(audioTrack.id)
            if (now.subtitle != subtitleId) selectSubtitle(subtitleId)
        }
        val before = mutablePlaying.value[TrackKind.SUBTITLE]
        mutablePlaying.value = listOfNotNull(audio, subtitle).associateBy { it.kind }
        mutableTracks.value = tracks
        mutableStreamInfo.value = StreamInfo(hasPicture = found.all.any { it.kind == null }, audioChannels = audioTrack?.channels?.takeIf { it > 0 })
        if (subtitle != before) mutableSubtitles.value = subtitle?.let { LibVlcSubtitles.NONE }
    }

    /** The tracks as the screens know them, by those of libVLC. */
    private fun VlcTracks.offered(): Map<VlcTrack, PlaybackTrack> = buildMap {
        for (track in all) {
            val kind = track.kind ?: continue
            put(track, PlaybackTrack("${kind.name.lowercase()}:${track.id}", kind, normalLanguage(track.language), track.label, if (kind == TrackKind.AUDIO) TrackSound.of(track.channels.takeIf { it > 0 }, track.format) else null))
        }
    }

    private fun Int.soundId() = "${TrackKind.AUDIO.name.lowercase()}:$this"

    private fun refreshState() {
        if (released) return
        val item = current
        mutableState.value = when {
            item == null -> failure ?: PlaybackState.Idle
            asked && interrupted -> PlaybackState.Interrupted
            asked && held -> PlaybackState.Held
            !item.isOpened && item.isPauseAsked -> PlaybackState.Paused
            item.isStarted && item.isBuffered && item.isPublished -> if (asked) PlaybackState.Playing else PlaybackState.Paused
            else -> PlaybackState.Preparing
        }
    }

    private fun checkAlive() = check(!released) { "engine released" }

    private companion object {
        const val MS_PER_SECOND = 1000L
        const val LOG_TAG = "QorvelPlayer"
        const val FULL_VOLUME = 1f
        const val FULL_BUFFER = 100f

        /** The channels of a sound and the size of a picture are waited for a moment, then for a second more while it plays: some never come, nor any sound at times. */
        const val LOOKS_BEFORE_PLAYING = 10
        const val MOST_LOOKS = 30
        const val LOOK_EVERY_MS = 50L

        /** Less than what a live is said to stall after. */
        const val LONGEST_STILL_MS = 5_000L
        const val REST_STEP_MS = 500L

        /** The main thread waits no longer for libVLC to stop: more than it usually takes, too little to be seen. */
        const val LONGEST_HOLD_MS = 300L

        /** Above the fallback close of the relay (4 s once the stop is asked): a stop it delays is not taken for one that never returns. */
        const val STUCK_AFTER_MS = 5_000L

        /** What libVLC is given to pause before it is stopped: the main thread waits for both, [LONGEST_HOLD_MS] in all. */
        const val LONGEST_PAUSE_MS = 100L

        val RELAYED = setOf("http", "https")

        /** Those of a live stream only: a list has no reason to name a file of the device. */
        val READ_BY_LIBVLC = setOf("rtsp", "rtp", "udp", "rtmp", "rtmps", "mms", "mmsh")
    }
}
