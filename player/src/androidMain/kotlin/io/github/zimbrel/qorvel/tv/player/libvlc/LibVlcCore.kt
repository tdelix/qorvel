package io.github.zimbrel.qorvel.tv.player.libvlc

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.net.toUri
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.interfaces.IVLCVout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** libVLC itself, loaded with the first stream it opens: one player, that each stream replaces the media of. */
internal class LibVlcCore(context: Context, private val userAgent: String, private val listener: VlcCore.Listener) : VlcCore {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var libVlc: LibVLC? = null
    private var media: Media? = null

    /** Written by the worker, read by the main thread for its surface. */
    @Volatile private var player: MediaPlayer? = null
    @Volatile private var subtitles: SubtitleReader? = null
    @Volatile private var isReleased = false

    // On the main thread alone, until the release.
    private var surface: Surface? = null
    private var attached: Surface? = null
    private var given: Surface? = null

    override fun open(address: String, options: List<String>) {
        val player = player ?: start()
        val opening = Media(libVlc, address.toUri())
        options.forEach(opening::addOption)
        media = opening
        player.setMedia(opening)
        player.play()
    }

    private fun start(): MediaPlayer {
        loadNativeLibraries()
        val vlc = LibVLC(context, ArrayList(OPTIONS)).also { libVlc = it }
        vlc.setUserAgent(userAgent, userAgent)
        subtitles = SubtitleReader { read -> main.post { listener.onSubtitles(read) } }
        val made = MediaPlayer(vlc)
        made.setEventListener(::tell)
        player = made
        // The surface came before: it is given before anything plays, for the first picture to go there.
        val done = CountDownLatch(1)
        main.post {
            attach(made)
            done.countDown()
        }
        done.await()
        return made
    }

    private fun tell(event: MediaPlayer.Event) = with(listener) {
        when (event.type) {
            MediaPlayer.Event.Playing -> onPlaying()
            MediaPlayer.Event.Buffering -> onBuffering(event.buffering)
            MediaPlayer.Event.TimeChanged -> onTime(event.timeChanged)
            MediaPlayer.Event.LengthChanged -> onLength(event.lengthChanged)
            MediaPlayer.Event.SeekableChanged -> onSeekable(event.seekable)
            MediaPlayer.Event.EndReached -> onEnded()
            MediaPlayer.Event.EncounteredError -> onError()
            MediaPlayer.Event.Vout -> if (event.voutCount > 0) onPicture()
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted -> onTracksChanged()
        }
    }

    override fun stop() {
        player?.let(::silence)
        player?.stop()
        player?.setMedia(null)
        media?.release()
        media = null
        subtitles?.forget()
    }

    /**
     * Pauses what plays, before it is stopped: a stop takes the network from libVLC, which finds there the end of the stream and plays out
     * the sound it has, for seconds, unless it is paused. It obeys within a few milliseconds, or not while it waits for bytes: it is then
     * stopped all the same.
     */
    private fun silence(player: MediaPlayer) {
        if (!player.isPlaying) return
        player.pause()
        val until = SystemClock.elapsedRealtime() + LONGEST_PAUSE_MS
        while (player.isPlaying && SystemClock.elapsedRealtime() < until) Thread.sleep(PAUSE_STEP_MS)
    }

    override fun resume() {
        player?.play()
    }

    override fun pause() {
        player?.pause()
    }

    override fun seekTo(positionMs: Long) {
        player?.setTime(positionMs, false)
    }

    override fun setVolume(volume: Float) {
        player?.setVolume((volume * FULL_VOLUME).roundToInt())
    }

    override fun tracks(): VlcTracks {
        val player = player ?: return VlcTracks(emptyList(), VlcCore.NO_TRACK, VlcCore.NO_TRACK)
        val told = media?.tracksNow().orEmpty().mapNotNull { track ->
            when (track.type) {
                IMedia.Track.Type.Audio -> VlcTrack(track.id, TrackKind.AUDIO, track.language, track.description, (track as? IMedia.AudioTrack)?.channels ?: 0)
                IMedia.Track.Type.Text -> VlcTrack(track.id, TrackKind.SUBTITLE, track.language, track.description)
                IMedia.Track.Type.Video -> VlcTrack(track.id, null, track.language, track.description, size = (track as? IMedia.VideoTrack)?.let { sizeOf(it.width, it.height, it.sarNum, it.sarDen) })
                else -> null
            }
        }
        val there = tracksThere(null, player.videoTracks.ids(), told) +
            tracksThere(TrackKind.AUDIO, player.audioTracks.ids(), told) +
            tracksThere(TrackKind.SUBTITLE, player.spuTracks.ids(), told)
        return VlcTracks(there, player.audioTrack, player.spuTrack)
    }

    /** Those of the real tracks: libVLC also lists the choice of none. */
    private fun Array<MediaPlayer.TrackDescription>?.ids(): List<Int> = orEmpty().map { it.id }.filter { it != VlcCore.NO_TRACK }

    /**
     * The tracks as libVLC knows them now. The class keeps for good those it was first asked for, when a sound does not say its channels
     * yet and another track may still come: its native method is asked instead.
     */
    private fun Media.tracksNow(): List<IMedia.Track> = try {
        (NATIVE_TRACKS.invoke(this) as Array<*>?).orEmpty().filterIsInstance<IMedia.Track>()
    } catch (e: ReflectiveOperationException) {
        Log.w(LOG_TAG, "libVLC tracks not read: ${e.javaClass.simpleName}")
        emptyList()
    }

    override fun selectAudio(id: Int) {
        player?.setAudioTrack(id)
    }

    override fun selectSubtitle(id: Int) {
        player?.setSpuTrack(id)
    }

    override fun delivered(): VlcDelivered {
        val stats = media?.stats ?: return VlcDelivered(0, 0)
        return VlcDelivered(maxOf(stats.readBytes, stats.demuxReadBytes).toLong(), stats.displayedPictures.toLong())
    }

    override fun setSurface(surface: Surface?) {
        this.surface = surface
        player?.let(::attach)
    }

    private fun attach(player: MediaPlayer) {
        val wanted = surface?.takeIf { it.isValid }
        if (wanted === attached) return
        val output = player.vlcVout
        output.detachViews()
        given?.release()
        attached = wanted
        given = wanted?.another()
        if (given == null) return
        output.setVideoSurface(given, null)
        subtitles?.let { output.setSubtitlesView(ViewOf(it.surface, context)) }
        output.setWindowSize(SubtitleReader.WIDTH, SubtitleReader.HEIGHT)
        output.attachViews { _, width, height, shownWidth, shownHeight, sarNum, sarDen ->
            onPicture(output, if (shownWidth > 0) shownWidth else width, if (shownHeight > 0) shownHeight else height, sarNum, sarDen)
        }
    }

    /**
     * Another way to the same surface. Drawn by the processor, a surface stays taken as long as the object it was drawn through is there,
     * and no decoder can start on it: this one goes with libVLC, the screen keeps its own.
     */
    private fun Surface.another(): Surface {
        val parcel = Parcel.obtain()
        try {
            writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return Surface.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    private fun onPicture(output: IVLCVout, width: Int, height: Int, sarNum: Int, sarDen: Int) {
        val size = sizeOf(width, height, sarNum, sarDen) ?: return
        // The subtitles are laid out over the picture alone, without bands: they are shown at its place.
        output.setWindowSize((SubtitleReader.HEIGHT.toFloat() * size.width / size.height).roundToInt(), SubtitleReader.HEIGHT)
        listener.onPictureSize(size)
    }

    private fun sizeOf(width: Int, height: Int, sarNum: Int, sarDen: Int): VideoSize? = when {
        width <= 0 || height <= 0 -> null
        sarNum <= 0 || sarDen <= 0 -> VideoSize(width, height)
        else -> VideoSize((width.toFloat() * sarNum / sarDen).roundToInt(), height)
    }

    override fun showPicture() {
        val player = player ?: return
        val picture = player.videoTracks?.firstOrNull { it.id != VlcCore.NO_TRACK }?.id ?: return
        player.setVideoTrack(VlcCore.NO_TRACK)
        player.setVideoTrack(picture)
    }

    /**
     * From the engine's thread, once libVLC has stopped: the main thread lets go of the views, as libVLC announces the size of the picture
     * there and reads its listener twice (it would be gone between the two for another thread). The wait is short: a main thread that is busy
     * is not held up for it, and its turn comes after what it was doing.
     */
    override fun detachViews() {
        val done = CountDownLatch(1)
        main.post {
            try {
                if (!isReleased) player?.vlcVout?.detachViews()
            } finally {
                done.countDown()
            }
        }
        done.await(DETACH_WAIT_MS, TimeUnit.MILLISECONDS)
    }

    override fun release() {
        isReleased = true
        // It detaches the surface itself.
        player?.release()
        player = null
        given?.release()
        given = null
        attached = null
        libVlc?.release()
        libVlc = null
        subtitles?.release()
        subtitles = null
    }

    /**
     * A view never shown, that stands for [surface]: libVLC accepts a second surface from a view alone, for it takes a first one given bare
     * as all it was to wait for.
     */
    private class ViewOf(private val surface: Surface, context: Context) : SurfaceView(context) {
        private val standing by lazy {
            object : SurfaceHolder by super.getHolder() {
                override fun getSurface(): Surface = this@ViewOf.surface

                // The surface lasts as long as the player: nothing to tell of it.
                override fun addCallback(callback: SurfaceHolder.Callback?) = Unit

                override fun removeCallback(callback: SurfaceHolder.Callback?) = Unit
            }
        }

        override fun getHolder(): SurfaceHolder = standing
    }

    private companion object {
        const val LOG_TAG = "QorvelPlayer"
        const val FULL_VOLUME = 100
        const val DETACH_WAIT_MS = 500L
        const val LONGEST_PAUSE_MS = 200L
        const val PAUSE_STEP_MS = 2L

        /**
         * Nothing in the log of the device, where an address would carry the account; nothing asked of a site about what plays. The output
         * is the one that keeps the subtitles apart from the picture, whatever decodes it: libVLC would sometimes choose the other.
         */
        val OPTIONS = listOf("--quiet", "--verbose=-1", "--no-metadata-network-access", "--vout=android_display,none", "--android-display-chroma=RV32")

        val NATIVE_TRACKS by lazy { Media::class.java.getDeclaredMethod("nativeGetTracks").apply { isAccessible = true } }
    }
}
