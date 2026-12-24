package io.github.zimbrel.qorvel.tv.player.libvlc

import android.os.Handler
import android.os.Looper
import android.view.Surface
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * libVLC without its native code: it reads the address it is given to the end, as libVLC would, and then says that it plays the tracks of
 * the test streams, or that it failed. [calls] keeps what was asked of it, in order, each once what it changes here can be read: a test
 * waits for a call from another thread.
 */
internal class FakeVlcCore(private val listener: VlcCore.Listener) : VlcCore {
    val calls: MutableList<String> = CopyOnWriteArrayList()

    /** The addresses opened and the options they came with. */
    val opened: MutableList<Pair<String, List<String>>> = CopyOnWriteArrayList()

    /** Whether the streams have French subtitles. */
    @Volatile var subtitled: () -> Boolean = { false }

    /** Whether the streams end once played, as one whose server gave only a part of it does; the others go on. */
    @Volatile var ending: () -> Boolean = { false }

    /** False: only what the test says is told. */
    @Volatile var playsByItself = true

    /** libVLC cannot be loaded, or gives no player. */
    @Volatile var isBroken = false

    @Volatile var channels = 1

    /** The sound the stream plays by itself. */
    @Volatile var sound = FRENCH

    @Volatile var pictures = 0L

    @Volatile var surface: Surface? = null
        private set

    /** How long libVLC takes to stop. */
    @Volatile var stopTakesMs = 0L

    /** libVLC does not come back from [stop] until [unstick]: what the native stop of an emulator does. */
    @Volatile var stopNeverReturns = false
    private val unstuck = java.util.concurrent.CountDownLatch(1)

    /** libVLC does not come back from [open] until [unstick]. */
    @Volatile var openNeverReturns = false

    fun unstick() = unstuck.countDown()

    /** Runs just before what came of a stream is told, on the thread that read it: a test holds it there. */
    @Volatile var beforeTelling: () -> Unit = {}

    /** The streams read to their end, by their turn. */
    private val ended: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    /** Whether the stream left was still open once libVLC had stopped: told that it ends, libVLC would play out all its sound first. */
    @Volatile var stoppedBeforeTheEnd: Boolean? = null
        private set

    /** Held to tell of a stream and to leave it: once [stop] returns, nothing more is told of it. */
    private val telling = Any()

    /** Held by libVLC for as long as it stops, and wanted by a change of surface. */
    private val input = ReentrantLock()

    @Volatile private var tracks = VlcTracks(emptyList(), VlcCore.NO_TRACK, VlcCore.NO_TRACK)
    @Volatile private var turn = 0
    @Volatile private var isMovable = false
    private val main = Handler(Looper.getMainLooper())

    /** Tells the engine something as libVLC does. */
    fun tell(what: VlcCore.Listener.() -> Unit) {
        main.post { listener.what() }
    }

    /** Tells it only while the stream opened at turn [opening] is the one open. */
    private fun tellOf(opening: Int, what: VlcCore.Listener.() -> Unit) = synchronized(telling) { if (turn == opening) tell(what) }

    override fun open(address: String, options: List<String>) {
        opened += address to options
        calls += "open"
        if (openNeverReturns) unstuck.await()
        check(!isBroken) { "no player for $address" }
        val opening = ++turn
        if (!playsByItself) return
        thread(isDaemon = true) {
            val read = try {
                read(address)
            } catch (_: IOException) {
                false
            } finally {
                ended += opening
            }
            synchronized(telling) {
                if (turn != opening) return@thread
                beforeTelling()
                if (!read) return@thread tell { onError() }
                play()
            }
            // What came of it takes a moment to play.
            if (ending()) main.postDelayed({ if (turn == opening) listener.onEnded() }, PLAYED_MS)
        }
    }

    /** The whole of it: a playlist and all it names. Asked for as a part, as libVLC does to know whether it can move in it. */
    private fun read(address: String, from: Int = 0): Boolean {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.setRequestProperty("Range", "bytes=$from-")
        if (connection.responseCode !in setOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL)) return false
        // As libVLC does, measured on Android 7: a Matroska file is one to move in, whatever its server gives of it.
        isMovable = connection.responseCode == HttpURLConnection.HTTP_PARTIAL || connection.getHeaderField("Accept-Ranges") == "bytes" || URL(address).path.endsWith(".mkv")
        val bytes = connection.inputStream.use { it.readBytes() }
        if (!bytes.decodeToString(0, minOf(bytes.size, 7)).startsWith("#EXTM3U")) return true
        return bytes.decodeToString().lines().filter { it.isNotBlank() && !it.startsWith("#") }.all { read(it) }
    }

    fun play() {
        findTracks()
        tell {
            onBuffering(0f)
            onTracksChanged()
            onLength(LENGTH_MS)
            onSeekable(isMovable)
            onPlaying()
            onBuffering(100f)
            onPicture()
        }
    }

    /** What is known of the tracks now, [channels] included; nothing is told of it, as libVLC does. */
    fun findTracks() {
        tracks = VlcTracks(
            listOfNotNull(
                VlcTrack(PICTURE, null, null, null, size = VideoSize(64, 64)),
                VlcTrack(FRENCH, TrackKind.AUDIO, "fra", null, channels),
                VlcTrack(ENGLISH, TrackKind.AUDIO, "eng", null, channels),
                VlcTrack(TEXT, TrackKind.SUBTITLE, "fra", null).takeIf { subtitled() },
            ),
            sound, VlcCore.NO_TRACK,
        )
    }

    /** How long libVLC takes to pause before it is stopped. */
    @Volatile var silenceTakesMs = 0L

    override fun silence(atMostMs: Long) {
        calls += "silence"
        Thread.sleep(minOf(silenceTakesMs, atMostMs))
    }

    override fun stop() {
        val left = synchronized(telling) { turn++ }
        calls += "stopping"
        if (stopNeverReturns) unstuck.await()
        input.withLock { Thread.sleep(stopTakesMs) }
        stoppedBeforeTheEnd = left !in ended
        tracks = VlcTracks(emptyList(), VlcCore.NO_TRACK, VlcCore.NO_TRACK)
        calls += "stop"
    }

    override fun resume() {
        calls += "resume"
    }

    override fun pause() {
        calls += "pause"
    }

    /** What libVLC still had to tell of the place it leaves comes first, then the stream is read from elsewhere. */
    override fun seekTo(positionMs: Long) {
        calls += "seek $positionMs"
        val (address, _) = opened.last()
        val opening = turn
        tell { onTime(0) }
        thread(isDaemon = true) {
            tellOf(opening) { onBuffering(0f) }
            if (!read(address, PART_FROM)) return@thread tellOf(opening) { onError() }
            tellOf(opening) {
                onTime(positionMs)
                onBuffering(100f)
            }
        }
    }

    override fun setVolume(volume: Float) {
        calls += "volume $volume"
    }

    override fun tracks(): VlcTracks = tracks

    override fun selectAudio(id: Int) {
        tracks = tracks.copy(audio = id)
        calls += "audio $id"
    }

    override fun selectSubtitle(id: Int) {
        tracks = tracks.copy(subtitle = id)
        calls += "subtitle $id"
    }

    override fun delivered() = VlcDelivered(bytes = 5, pictures = pictures)

    override fun setSurface(surface: Surface?) {
        input.withLock { this.surface = surface }
    }

    override fun showPicture() {
        calls += "show picture"
    }

    /** How the views were let go of: where, whether libVLC had stopped and was not yet released; null until they are. */
    @Volatile var detachedOnMain: Boolean? = null
        private set
    @Volatile var detachedAfterStop: Boolean? = null
        private set
    @Volatile var detachedBeforeRelease: Boolean? = null
        private set

    /** How long letting go of them takes. */
    @Volatile var detachTakesMs = 0L

    override fun detachViews() {
        detachedOnMain = Looper.myLooper() == Looper.getMainLooper()
        detachedAfterStop = calls.lastOrNull() == "stop"
        detachedBeforeRelease = "release" !in calls
        Thread.sleep(detachTakesMs)
    }

    override fun release() {
        surface = null
        calls += "release"
    }

    companion object {
        /** What the fake stream says it lasts. */
        const val LENGTH_MS = 6_000L
        private const val PLAYED_MS = 1_000L

        /** Where in the stream it reads from once moved, in bytes. */
        const val PART_FROM = 1_880
        const val PICTURE = 255
        const val FRENCH = 256
        const val ENGLISH = 257
        const val TEXT = 258
    }
}
