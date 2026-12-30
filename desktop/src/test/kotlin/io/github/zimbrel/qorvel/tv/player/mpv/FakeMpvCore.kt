package io.github.zimbrel.qorvel.tv.player.mpv

import com.sun.jna.Pointer
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * mpv without its native code: it reads the address it is given to the end, as mpv would, then says that it plays the tracks of the test
 * streams, or that it failed. [calls] keeps what was asked of it.
 */
internal class FakeMpvCore(private val listener: MpvCore.Listener) : MpvCore {
    val calls: MutableList<String> = CopyOnWriteArrayList()
    val properties = ConcurrentHashMap<String, String>()

    /** Whether the streams have French subtitles. */
    @Volatile var isSubtitled: () -> Boolean = { false }

    /** Whether the streams end once played, as one whose server gave only a part of it does; the others go on. */
    @Volatile var isEnding: () -> Boolean = { false }

    /** Whether the streams are played as they come, a picture drawn for each piece of them, rather than read to their end first. */
    @Volatile var isLasting = false

    /** False: only what the test says is told. */
    @Volatile var playsByItself = true

    @Volatile override var pictures = 0L

    @Volatile var output: PictureOutput? = null
        private set
    private val drawing = Any()

    @Volatile private var last = 0L
    private val events = Executors.newSingleThreadScheduledExecutor { Thread(it, "fake-mpv").apply { isDaemon = true } }

    /** Tells the engine something, as mpv does: on the thread of its events. */
    fun tell(vararg told: MpvEvent) {
        if (!events.isShutdown) events.execute { told.forEach(listener::onEvent) }
    }

    fun change(property: String, value: String?) = tell(MpvEvent.Changed(property, value))

    override fun command(vararg arguments: String): Boolean {
        // Not its addresses: a test looks for them where they are not to be.
        calls += if (arguments[0] == "loadfile") "loadfile" else arguments.joinToString(" ")
        when (arguments[0]) {
            "loadfile" -> load(arguments[1])
            "stop" -> stop()
            "seek" -> seek(arguments[1])
        }
        return true
    }

    private fun load(address: String) {
        val entry = ++last
        properties["playlist/0/id"] = entry.toString()
        val start = properties["start"]?.toDoubleOrNull() ?: 0.0
        tell(MpvEvent.Started(entry))
        if (!playsByItself) return
        if (isLasting) {
            thread(isDaemon = true) { playAsItComes(entry, address) }
            return
        }
        thread(isDaemon = true) {
            val isRead = try {
                read(address, start)
            } catch (_: IOException) {
                false
            }
            events.execute {
                if (last != entry) return@execute
                if (!isRead) return@execute listener.onEvent(MpvEvent.Ended(EndReason.FAILED, LOADING_FAILED))
                findTracks()
                tellAll(
                    MpvEvent.Loaded, MpvEvent.Changed("duration", LENGTH), MpvEvent.Changed("seekable", if (isMovable) "yes" else "no"),
                    MpvEvent.Changed("time-pos", start.toString()), MpvEvent.PictureChanged, MpvEvent.Playing,
                )
                pictures++
                if (isEnding()) events.schedule({ if (last == entry) listener.onEvent(MpvEvent.Ended(EndReason.FINISHED)) }, PLAYED_MS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun playAsItComes(entry: Long, address: String) {
        var isPlaying = false
        val end = try {
            URI(address).toURL().openStream().use { stream ->
                val piece = ByteArray(4 * 1024)
                while (last == entry && stream.read(piece) >= 0) {
                    draw()
                    if (isPlaying) continue
                    isPlaying = true
                    events.execute {
                        if (last != entry) return@execute
                        findTracks()
                        tellAll(MpvEvent.Loaded, MpvEvent.PictureChanged, MpvEvent.Playing)
                    }
                }
            }
            MpvEvent.Ended(EndReason.FINISHED)
        } catch (_: IOException) {
            MpvEvent.Ended(EndReason.FAILED, LOADING_FAILED)
        }
        if (last == entry) tell(end)
    }

    private fun draw() = synchronized(drawing) {
        pictures++
        output?.draw(PICTURE_WIDTH, PICTURE_HEIGHT) { address, rowBytes ->
            repeat(PICTURE_HEIGHT) { y -> repeat(PICTURE_WIDTH) { x -> Pointer(address).setInt(y.toLong() * rowBytes + x * 4, written(RED)) } }
            true
        }
    }

    private fun tellAll(vararg told: MpvEvent) = told.forEach(listener::onEvent)

    private fun stop() {
        last++
        tell(MpvEvent.Ended(EndReason.STOPPED))
    }

    private fun seek(seconds: String) {
        if (!playsByItself) return
        // What it still had to tell of the place it leaves comes first.
        tell(MpvEvent.Changed("time-pos", "0.1"), MpvEvent.Playing, MpvEvent.Changed("time-pos", seconds))
    }

    @Volatile private var isMovable = false

    /** The whole of it: a playlist and all it names, but what is over before [start], in seconds. */
    private fun read(address: String, start: Double): Boolean {
        val connection = URI(address).toURL().openConnection() as HttpURLConnection
        connection.setRequestProperty("Range", "bytes=0-")
        if (connection.responseCode !in setOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL)) return false
        isMovable = connection.responseCode == HttpURLConnection.HTTP_PARTIAL
        val bytes = connection.inputStream.use { it.readBytes() }
        if (!bytes.decodeToString(0, minOf(bytes.size, 7)).startsWith("#EXTM3U")) return true
        var end = 0.0
        return bytes.decodeToString().lines().filter { line ->
            if (line.startsWith(SEGMENT)) end += line.removePrefix(SEGMENT).substringBefore(',').toDouble()
            line.isNotBlank() && !line.startsWith("#") && (end == 0.0 || end > start)
        }.all { read(it, start) }
    }

    fun findTracks() {
        val tracks = listOfNotNull(
            mapOf("type" to "video", "id" to "1"),
            mapOf("type" to "audio", "id" to "1", "lang" to "fra", "selected" to "yes", "demux-channel-count" to "1"),
            mapOf("type" to "audio", "id" to "2", "lang" to "eng", "demux-channel-count" to "1"),
            mapOf("type" to "sub", "id" to "1", "lang" to "fra").takeIf { isSubtitled() },
        )
        properties.keys.removeAll { it.startsWith("track-list/") }
        properties["track-list/count"] = tracks.size.toString()
        tracks.forEachIndexed { index, track -> track.forEach { (name, value) -> properties["track-list/$index/$name"] = value } }
        properties["dwidth"] = "64"
        properties["dheight"] = "64"
        properties["audio-params/channel-count"] = "1"
    }

    override fun set(property: String, value: String): Boolean {
        calls += "$property=$value"
        properties[property] = value
        return true
    }

    override fun get(property: String): String? = properties[property]

    override fun setOutput(output: PictureOutput?) {
        synchronized(drawing) { this.output = output }
    }

    override fun release() {
        calls += "release"
        last++
        events.shutdown()
    }

    companion object {
        const val LOADING_FAILED = -13
        private const val PICTURE_WIDTH = 64
        private const val PICTURE_HEIGHT = 64
        private const val RED = 0xFFFE0000.toInt()
        private const val SEGMENT = "#EXTINF:"
        private const val LENGTH = "6.000000"
        private const val PLAYED_MS = 1_000L
    }
}
