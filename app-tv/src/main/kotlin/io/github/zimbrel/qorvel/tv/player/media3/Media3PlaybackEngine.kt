package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import android.view.Surface
import android.view.accessibility.CaptioningManager
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import io.github.zimbrel.qorvel.core.sources.ConnectionLimit
import io.github.zimbrel.qorvel.tv.player.Delivered
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.Subtitles
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import android.util.Log as AndroidLog
import androidx.media3.common.VideoSize as Media3VideoSize

/**
 * The Media3 engine: one [ExoPlayer] for the engine's life, each item given its own media source over the app's OkHttp with the
 * channel's headers, so zapping never rebuilds the player. Its streams have a pool of their own that keeps no connection once it is
 * done with: a panel may count one left idle, after a redirect to the server of its streams or at the end of a segment, as a second
 * stream of the account. Their calls are cancelled as the item is left: a read from a server that went silent would otherwise hold
 * its connection until it times out. Called on the main thread, like the player it wraps. Errors keep their code only: a Media3
 * message may quote the stream address, which is also why Media3 logs through [MessageFreeLogger].
 *
 * @param defaultUserAgent sent when the item has no `User-Agent` of its own (the shared client's).
 * @param gate shared by every engine of the app: no stream of one opens beside one of another.
 * @param playerFactory builds the one player; a test player in JVM tests.
 */
@OptIn(UnstableApi::class)
class Media3PlaybackEngine(
    context: Context,
    private val okHttp: OkHttpClient,
    private val defaultUserAgent: String,
    private val gate: StreamGate = StreamGate(),
    playerFactory: (Context) -> ExoPlayer = { ExoPlayer.Builder(it).build() },
) : PlaybackEngine<Surface> {
    private val player: ExoPlayer = playerFactory(context)
    private val calls = OpenCalls()
    private val streams: OkHttpClient = okHttp.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).eventListener(calls).build()

    /** The bytes and the pictures of the current item; those of the item before go on counting in their own. */
    private var bytes = AtomicLong()
    private var frames = AtomicLong()
    private var frameCounter: VideoFrameMetadataListener? = null
    private val captions: CaptioningManager? = context.getSystemService()
    private val mutableState = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    private val mutableTracks = MutableStateFlow<List<PlaybackTrack>>(emptyList())
    private val mutablePlaying = MutableStateFlow<Map<TrackKind, PlaybackTrack>>(emptyMap())
    private val mutableVideoSize = MutableStateFlow<VideoSize?>(null)
    private val mutableStreamInfo = MutableStateFlow<StreamInfo?>(null)
    private val mutableSubtitles = MutableStateFlow<Subtitles?>(null)

    /** The Media3 group and index behind each offered track, by its id. */
    private var trackSources: Map<String, Pair<TrackGroup, Int>> = emptyMap()
    private var prepared = false

    /** What [play] and [pause] asked: the player that no longer agrees was paused by the system. */
    private var asked = false
    private var failure: PlaybackState.Failed? = null
    private var released = false

    override val state: StateFlow<PlaybackState> = mutableState
    override val tracks: StateFlow<List<PlaybackTrack>> = mutableTracks
    override val playing: StateFlow<Map<TrackKind, PlaybackTrack>> = mutablePlaying
    override val videoSize: StateFlow<VideoSize?> = mutableVideoSize
    override val streamInfo: StateFlow<StreamInfo?> = mutableStreamInfo
    override val subtitles: StateFlow<Subtitles?> = mutableSubtitles
    override val positionMs: Long get() = if (prepared && !released) player.currentPosition else 0

    override fun delivered(): Delivered = Delivered(bytes.get(), frames.get())

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refreshState()

        override fun onTracksChanged(tracks: Tracks) {
            offer(tracks)
            mutableStreamInfo.value = tracks.takeUnless { it.isEmpty }?.describe()
            // Not the last ones of the player: they may be those of the item before.
            showSubtitles(null)
        }

        override fun onCues(cueGroup: CueGroup) = showSubtitles(cueGroup.cues)

        override fun onVideoSizeChanged(videoSize: Media3VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                mutableVideoSize.value = VideoSize((videoSize.width * videoSize.pixelWidthHeightRatio).roundToInt(), videoSize.height)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val status = error.httpStatus()
            // The code and the classes only: a message may quote the address.
            AndroidLog.w(LOG_TAG, "playback failed: ${error.errorCodeName} ${error.cause?.javaClass?.simpleName}${status?.let { " HTTP $it" }.orEmpty()}")
            failure = PlaybackState.Failed(error.toPlaybackError(), status)
            refreshState()
        }
    }

    init {
        Log.setLogger(MessageFreeLogger)
        player.addListener(listener)
        // The sound is shared as everywhere on Android: Media3 asks for it, gives it back, waits, lowers it or pauses.
        player.setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            /* handleAudioFocus = */ true,
        )
        player.setHandleAudioBecomingNoisy(true)
    }

    override fun prepare(item: PlaybackItem) {
        checkAlive()
        failure = null
        withdrawTracks()
        mutableVideoSize.value = null
        mutableStreamInfo.value = null
        mutableSubtitles.value = null
        bytes = AtomicLong()
        val pictures = AtomicLong()
        frames = pictures
        // From now on, nothing of the item before opens a connection; and what it holds is closed.
        val source = mediaSource(item, gate.ticket(), bytes)
        calls.cancelAll()
        if (source == null) {
            prepared = false
            failure = PlaybackState.Failed(PlaybackError.FORMAT)
            player.stop()
            refreshState()
            return
        }
        prepared = true
        player.setMediaSource(source)
        // On the playback thread, for each picture about to be shown. Given after the item, in the same queue: the pictures of the item
        // before, until the player takes this one, are counted in their own.
        val counter = VideoFrameMetadataListener { _, _, _, _ -> pictures.incrementAndGet() }
        frameCounter = counter
        player.setVideoFrameMetadataListener(counter)
        player.prepare()
        mutableState.value = PlaybackState.Preparing
    }

    override fun play() {
        checkAlive()
        check(prepared) { "nothing prepared" }
        asked = true
        player.playWhenReady = true
        refreshState()
    }

    override fun pause() {
        checkAlive()
        check(prepared) { "nothing prepared" }
        asked = false
        player.playWhenReady = false
        refreshState()
    }

    override fun stop() {
        checkAlive()
        prepared = false
        failure = null
        withdrawTracks()
        player.stop()
        calls.cancelAll()
        mutableVideoSize.value = null
        mutableStreamInfo.value = null
        mutableSubtitles.value = null
        refreshState()
    }

    override fun selectTrack(track: PlaybackTrack) {
        checkAlive()
        require(track in mutableTracks.value) { "track ${track.id} not offered" }
        val (group, index) = trackSources.getValue(track.id)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group, index))
            .apply { if (track.kind == TrackKind.SUBTITLE) setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false) }
            .build()
    }

    override fun turnSubtitlesOff() {
        checkAlive()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    override fun forgetChoices() {
        checkAlive()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
    }

    private fun withdrawTracks() {
        mutableTracks.value = emptyList()
        mutablePlaying.value = emptyMap()
        trackSources = emptyMap()
    }

    override fun setPreferredLanguages(audio: List<String>, subtitles: List<String>?) {
        checkAlive()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguages(*audio.toTypedArray())
            .apply {
                if (subtitles == null) setPreferredTextLanguageAndRoleFlagsToCaptioningManagerSettings()
                else setPreferredTextLanguages(*subtitles.toTypedArray())
            }
            // A stream may mark one to be shown whatever was asked for.
            .setIgnoredTextSelectionFlags(
                when {
                    subtitles == null && captions?.isEnabled != true -> C.SELECTION_FLAG_DEFAULT
                    subtitles?.isEmpty() == true -> C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED
                    else -> 0
                },
            )
            .build()
    }

    override fun setSurface(surface: Surface?) {
        checkAlive()
        player.setVideoSurface(surface)
    }

    override fun release() {
        checkAlive()
        released = true
        prepared = false
        player.removeListener(listener)
        frameCounter?.let(player::clearVideoFrameMetadataListener)
        player.release()
        calls.cancelAll()
        mutableVideoSize.value = null
        mutableStreamInfo.value = null
        mutableSubtitles.value = null
        mutableState.value = PlaybackState.Idle
    }

    /**
     * The item's own source: its `User-Agent` (or the default one, never both) and its other headers, each
     * sent where [forChannel] lets it go. Null for a type whose Media3 module the app does not ship (RTSP,
     * DASH, SmoothStreaming): the factory throws there, with exceptions it does not document.
     */
    private fun mediaSource(item: PlaybackItem, ticket: Long, received: AtomicLong): MediaSource? {
        val client = streams.forChannel(item)
        val upstream = OkHttpDataSource.Factory(Call.Factory { request -> client.newCall(request).also(calls::add) })
            .setTransferListener(Counting(received))
            .setUserAgent(item.headers.entries.firstOrNull { it.key.equals(USER_AGENT, ignoreCase = true) }?.value ?: defaultUserAgent)
            .setDefaultRequestProperties(item.headers.filterKeys { !it.equals(USER_AGENT, ignoreCase = true) })
        val factory = DefaultMediaSourceFactory(DataSource.Factory { GatedDataSource(upstream.createDataSource(), gate, ticket) })
        factory.setLoadErrorHandlingPolicy(if (item.isRecording) NeverFromTheBeginning else LiveRetries)
        return try {
            factory.createMediaSource(MediaItem.fromUri(item.url))
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun refreshState() {
        if (released) return
        val failed = failure
        if (prepared && player.playbackState == Player.STATE_ENDED) {
            prepared = false
            // At the end of its item, the player keeps the sound: another app would wait for it.
            player.stop()
        }
        mutableState.value = when {
            failed != null -> failed.also { prepared = false }
            !prepared -> PlaybackState.Idle
            asked && !player.playWhenReady -> PlaybackState.Interrupted
            asked && player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> PlaybackState.Held
            player.playbackState == Player.STATE_READY -> if (player.playWhenReady) PlaybackState.Playing else PlaybackState.Paused
            else -> PlaybackState.Preparing
        }
    }

    /** Shows [cues], or goes on with those shown when null, as long as a subtitle track plays. */
    private fun showSubtitles(cues: List<Cue>?) {
        mutableSubtitles.value = when {
            !prepared || !player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) -> null
            cues == null -> mutableSubtitles.value ?: Media3Subtitles(emptyList())
            else -> Media3Subtitles(cues)
        }
    }

    private fun offer(tracks: Tracks) {
        // The player may still tell of a stream it was told to leave.
        if (!prepared) return withdrawTracks()
        val selected = mutableMapOf<TrackKind, PlaybackTrack>()
        val sources = linkedMapOf<String, Pair<TrackGroup, Int>>()
        val offered = buildList {
            tracks.groups.forEach { group ->
                val kind = when (group.type) {
                    C.TRACK_TYPE_AUDIO -> TrackKind.AUDIO
                    C.TRACK_TYPE_TEXT -> TrackKind.SUBTITLE
                    else -> return@forEach
                }
                for (index in 0 until group.length) {
                    if (!group.isTrackSupported(index)) continue
                    val format = group.getTrackFormat(index)
                    val id = "${group.mediaTrackGroup.id}:$index"
                    sources[id] = group.mediaTrackGroup to index
                    val track = PlaybackTrack(id = id, kind = kind, language = format.language, label = format.label)
                    if (group.isTrackSelected(index)) selected[kind] = track
                    add(track)
                }
            }
        }
        trackSources = sources
        mutablePlaying.value = selected
        mutableTracks.value = offered
    }

    private fun Tracks.describe() = StreamInfo(
        hasPicture = isTypeSelected(C.TRACK_TYPE_VIDEO),
        audioChannels = groups.filter { it.type == C.TRACK_TYPE_AUDIO }.firstNotNullOfOrNull { group ->
            (0 until group.length).firstOrNull(group::isTrackSelected)
                ?.let { group.getTrackFormat(it).channelCount }?.takeIf { it != Format.NO_VALUE }
        },
        hdr = groups.filter { it.type == C.TRACK_TYPE_VIDEO }.firstNotNullOfOrNull { group ->
            (0 until group.length).firstOrNull(group::isTrackSelected)?.let { group.getTrackFormat(it) }
        }?.colorInfo.isHdr(),
    )

    private fun checkAlive() = check(!released) { "engine released" }

    private companion object {
        const val LOG_TAG = "QorvelPlayer"

        /** The status the server answered the stream with, when that is the failure. */
        fun PlaybackException.httpStatus(): Int? =
            if (errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) (cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode else null

        fun PlaybackException.toPlaybackError(): PlaybackError = when (errorCode) {
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                if (httpStatus()?.let(ConnectionLimit::isReached) == true) PlaybackError.LIMIT_REACHED else PlaybackError.NETWORK
            in DECODER_CODES -> PlaybackError.DECODER
            in FORMAT_CODES -> PlaybackError.FORMAT
            else -> PlaybackError.NETWORK
        }

        /** Decoding (4xxx) and audio output (5xxx) errors. */
        val DECODER_CODES = 4000..5999

        /** Parsing (3xxx) and DRM (6xxx) errors: another engine may read the stream. */
        val FORMAT_CODES = (3000..3999) + (6000..6999)
    }
}

/** The calls of the streams not done yet, their body included, to cancel as the item is left. */
private class OpenCalls : EventListener() {
    private val open: MutableSet<Call> = Collections.synchronizedSet(mutableSetOf())

    fun add(call: Call) {
        open += call
    }

    /** Closes their connections: a read waiting on them fails at once. */
    fun cancelAll() = synchronized(open) { open.toList().also { open.clear() } }.forEach(Call::cancel)

    override fun callEnd(call: Call) {
        open -= call
    }

    override fun callFailed(call: Call, ioe: IOException) {
        open -= call
    }
}

/** Adds the bytes received from the network to [received]. */
@OptIn(UnstableApi::class)
private class Counting(private val received: AtomicLong) : TransferListener {
    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork) received.addAndGet(bytesTransferred.toLong())
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
}

/**
 * Asks a provider nothing again once it answered a status: whatever it was, it would see a burst. Asks again at most
 * [MOST_RETRIES] times after a cut of the network, 1 then 2 seconds later; the engine fails then, and the caller decides.
 */
@OptIn(UnstableApi::class)
private open class SparingRetries : DefaultLoadErrorHandlingPolicy(MOST_RETRIES) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val answered = generateSequence<Throwable>(loadErrorInfo.exception) { it.cause }.take(MAX_CAUSES)
            .any { it is HttpDataSource.InvalidResponseCodeException }
        return when {
            answered || loadErrorInfo.errorCount > MOST_RETRIES -> C.TIME_UNSET
            // What Media3 itself gives up on: a malformed answer, a file gone.
            super.getRetryDelayMsFor(loadErrorInfo) == C.TIME_UNSET -> C.TIME_UNSET
            else -> loadErrorInfo.errorCount * RETRY_STEP_MS
        }
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = MOST_RETRIES

    // Media3 would exclude a refused variant or location and ask for the next one: a new request on the same status.
    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorInfo,
    ): LoadErrorHandlingPolicy.FallbackSelection? = null
}

private const val MOST_RETRIES = 2
private const val RETRY_STEP_MS = 1_000L
private const val MAX_CAUSES = 8

/** Whether it is a stream read from end to end, not a segment, once something of it came. */
@OptIn(UnstableApi::class)
private val LoadErrorHandlingPolicy.LoadErrorInfo.isOfStreamUnderWay: Boolean
    get() = mediaLoadData.dataType == C.DATA_TYPE_MEDIA && mediaLoadData.trackFormat == null && loadEventInfo.bytesLoaded > 0

/**
 * Lets a stream that breaks off fail once what came of it was seen. Given any delay, Media3 would ask for it again as it runs out,
 * without that delay and with its count of errors starting anew: at once, and as often as it breaks off. The caller spaces its tries,
 * and composes an address for each. A playlist and a segment are asked for again as usual.
 */
@OptIn(UnstableApi::class)
private object LiveRetries : SparingRetries() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long =
        if (loadErrorInfo.isOfStreamUnderWay) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)
}

/**
 * Lets a cut recording fail when its length is unknown: the player can only load it again from its first byte, and would show the beginning
 * as if it were the rest. With a length it asks for the missing bytes, and a playlist for the missing segment: those go on as usual.
 */
@OptIn(UnstableApi::class)
private object NeverFromTheBeginning : SparingRetries() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val hasLength = loadErrorInfo.loadEventInfo.responseHeaders.keys.any { it.equals("Content-Length", ignoreCase = true) }
        return if (loadErrorInfo.isOfStreamUnderWay && !hasLength) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)
    }
}

/** Whether a picture of these colours is of a high dynamic range, as its transfer says: PQ or HLG. Unknown, it is not said to be. */
@OptIn(UnstableApi::class)
internal fun ColorInfo?.isHdr(): Boolean = this?.colorTransfer == C.COLOR_TRANSFER_ST2084 || this?.colorTransfer == C.COLOR_TRANSFER_HLG
