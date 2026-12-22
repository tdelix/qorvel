package io.github.zimbrel.qorvel.tv.player.libvlc

import android.os.Handler
import android.os.Looper
import android.view.Surface
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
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

    /** Held by libVLC for as long as it stops, and wanted by a change of surface. */
    private val input = ReentrantLock()

    @Volatile private var tracks = VlcTracks(emptyList(), VlcCore.NO_TRACK, VlcCore.NO_TRACK)
    @Volatile private var turn = 0
    private val main = Handler(Looper.getMainLooper())

    /** Tells the engine something as libVLC does. */
    fun tell(what: VlcCore.Listener.() -> Unit) {
        main.post { listener.what() }
    }

    override fun open(address: String, options: List<String>) {
        opened += address to options
        Thread.sleep(50)
        calls += "open"
        check(!isBroken) { "no player for $address" }
        val opening = ++turn
        if (!playsByItself) return
        thread(isDaemon = true) {
            val read = try {
                read(address)
            } catch (_: IOException) {
                false
            }
            if (turn != opening) return@thread
            if (!read) return@thread tell { onError() }
            play()
            // What came of it takes a moment to play.
            if (ending()) main.postDelayed({ if (turn == opening) listener.onEnded() }, PLAYED_MS)
        }
    }

    /** The whole of it: a playlist and all it names. */
    private fun read(address: String): Boolean {
        val connection = URL(address).openConnection() as HttpURLConnection
        if (connection.responseCode != HttpURLConnection.HTTP_OK) return false
        val bytes = connection.inputStream.use { it.readBytes() }
        if (!bytes.decodeToString(0, minOf(bytes.size, 7)).startsWith("#EXTM3U")) return true
        return bytes.decodeToString().lines().filter { it.isNotBlank() && !it.startsWith("#") }.all(::read)
    }

    fun play() {
        findTracks()
        tell {
            onBuffering(0f)
            onTracksChanged()
            onLength(LENGTH_MS)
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

    override fun stop() {
        turn++
        input.withLock { Thread.sleep(stopTakesMs) }
        tracks = VlcTracks(emptyList(), VlcCore.NO_TRACK, VlcCore.NO_TRACK)
        calls += "stop"
    }

    override fun resume() {
        calls += "resume"
    }

    override fun pause() {
        calls += "pause"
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

    override fun release() {
        surface = null
        calls += "release"
    }

    companion object {
        /** What the fake stream says it lasts. */
        const val LENGTH_MS = 6_000L
        private const val PLAYED_MS = 1_000L
        const val PICTURE = 255
        const val FRENCH = 256
        const val ENGLISH = 257
        const val TEXT = 258
    }
}
