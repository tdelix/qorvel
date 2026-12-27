package io.github.zimbrel.qorvel.desktop.trial

import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import io.github.zimbrel.qorvel.desktop.picture.ComposePicture
import io.github.zimbrel.qorvel.tv.player.mpv.EndReason
import io.github.zimbrel.qorvel.tv.player.mpv.MpvEvent
import io.github.zimbrel.qorvel.tv.player.mpv.MpvLibrary
import io.github.zimbrel.qorvel.tv.player.mpv.NativeMpvCore
import java.awt.Canvas
import java.nio.ByteBuffer
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.log.LogEventListener
import uk.co.caprica.vlcj.log.LogLevel
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.RenderCallback

/** One way to have the picture in the window. */
enum class Mode(val argument: String, val title: String, val isInCompose: Boolean) {
    MPV_IMAGE("mpv-image", "libmpv, image dessinée par Compose", true),
    MPV_WINDOW("mpv-fenetre", "libmpv, fenêtre native", false),
    VLC_IMAGE("vlc-image", "vlcj, image dessinée par Compose", true),
    VLC_WINDOW("vlc-fenetre", "vlcj, fenêtre native", false),
}

/** One engine, one stream at a time. Nothing here is called on the thread of the window. */
interface TrialEngine : AutoCloseable {
    val versions: String

    /** Said once the stream plays: `non`, or what decodes it. */
    val decoding: String

    /** The pictures it says it lost since the start. */
    val lost: Long?

    /** Those it says it showed: for a window of its own, whose pictures Compose does not see. */
    val shown: Long?

    /** Whether it says that the stream last opened has its picture. */
    val hasPicture: Boolean

    /** Why nothing plays, null as long as it may. */
    val failure: String?

    fun open(url: String)

    /** Returns once nothing of the stream is open. */
    fun stop()

    companion object {
        /** Fails when the library of the engine is not there. */
        fun of(mode: Mode, picture: ComposePicture, canvas: Canvas): TrialEngine = when (mode) {
            Mode.MPV_IMAGE -> MpvTrial(picture, null)
            Mode.MPV_WINDOW -> MpvTrial(null, canvas)
            Mode.VLC_IMAGE -> VlcTrial(picture, null)
            Mode.VLC_WINDOW -> VlcTrial(null, canvas)
        }
    }
}

private class MpvTrial(picture: ComposePicture?, canvas: Canvas?) : TrialEngine {
    @Volatile override var hasPicture = false
        private set

    @Volatile override var failure: String? = null
        private set

    private val library = MpvLibrary.find()
    private val errors = canvas?.let { WindowErrors() }
    private val core = NativeMpvCore(library, if (canvas == null) IN_MEMORY else inWindow(canvas), emptyList()) { event ->
        when (event) {
            MpvEvent.Playing -> hasPicture = true
            is MpvEvent.Ended -> if (event.reason == EndReason.FAILED) failure = library.mpv_error_string(event.error)
            else -> Unit
        }
    }.apply { setOutput(picture) }

    override val versions: String
        get() {
            val api = library.mpv_client_api_version().toLong()
            return "${core.get("mpv-version")}, API ${api shr 16}.${api and 0xFFFF}, FFmpeg ${core.get("ffmpeg-version")}"
        }

    override val decoding: String
        get() {
            val hardware = core.get("hwdec-current")?.takeIf { it != "no" && it.isNotEmpty() }
            val output = listOfNotNull(core.get("current-vo"), core.get("current-gpu-context")).joinToString("/")
            return "${hardware ?: "non"} [$output]"
        }

    override val lost: Long?
        get() = listOfNotNull(core.get("frame-drop-count"), core.get("decoder-frame-drop-count")).mapNotNull(String::toLongOrNull).takeIf { it.isNotEmpty() }?.sum()

    override val shown: Long? get() = null

    override fun open(url: String) {
        hasPicture = false
        failure = null
        core.command("loadfile", url)
    }

    override fun stop() {
        core.command("stop")
    }

    override fun close() {
        core.release()
        errors?.giveBack()
    }

    private companion object {
        val COMMON = mapOf("volume" to "40", "demuxer-lavf-o" to "http_multiple=0")

        /** The decoder has to give the picture back to the memory, and the conversion of its colours is the fastest there is. */
        val IN_MEMORY = COMMON + mapOf("vo" to NativeMpvCore.MEMORY_OUTPUT, "hwdec" to "auto-copy", "sws-fast" to "yes", "sws-allow-zimg" to "yes", "zimg-fast" to "yes")

        /**
         * On X11, XWayland included: mpv draws in the window of another nowhere else on Linux. Its own window stays from one stream to the
         * next, see [WindowErrors].
         */
        fun inWindow(canvas: Canvas) = COMMON + mapOf("wid" to canvas.xid().toString(), "vo" to "gpu,xv,x11", "gpu-context" to "x11egl", "hwdec" to "auto-safe", "force-window" to "yes")

        fun Canvas.xid(): Long {
            // What JNA asks for the number of a window.
            System.loadLibrary("jawt")
            return Native.getComponentID(this)
        }
    }
}

/**
 * What hears the errors of X11, one for the whole process: that of AWT, which passes over them. mpv puts its own, then none once its window
 * is gone: the next error, however harmless, would end the process.
 */
private class WindowErrors {
    private val setter = NativeLibrary.getInstance("libX11.so.6").getFunction("XSetErrorHandler")
    private val ofAwt: Pointer? = set(null).also(::set)

    fun giveBack() {
        set(ofAwt)
    }

    private fun set(handler: Pointer?): Pointer? = setter.invokePointer(arrayOf(handler))
}

private class VlcTrial(picture: ComposePicture?, canvas: Canvas?) : TrialEngine {
    @Volatile override var hasPicture = false
        private set

    @Volatile override var failure: String? = null
        private set

    @Volatile private var hardware: String? = null

    // Said by libVLC itself; what it logs besides names the stream, and goes nowhere.
    private val heard = LogEventListener { _, _, _, _, _, _, _, message ->
        HARDWARE.find(message.orEmpty())?.let { hardware = it.groupValues[1] }
    }
    private val factory = MediaPlayerFactory("--no-video-title-show", "--no-osd", "--no-snapshot-preview", "--no-metadata-network-access")
    private val log = factory.application().newLog()?.apply {
        level = LogLevel.DEBUG
        addLogListener(heard)
    }
    private val player = factory.mediaPlayers().newEmbeddedMediaPlayer()
    private val drawing = picture?.let(::Drawing)

    init {
        val surfaces = factory.videoSurfaces()
        player.videoSurface().set(if (drawing != null) surfaces.newVideoSurface(drawing, drawing, true) else surfaces.newVideoSurface(checkNotNull(canvas)))
        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun videoOutput(mediaPlayer: MediaPlayer, newCount: Int) {
                if (newCount > 0) hasPicture = true
            }

            override fun error(mediaPlayer: MediaPlayer) {
                failure = "erreur de libVLC"
            }
        })
    }

    override val versions: String get() = "libVLC ${factory.application().version()}, vlcj 4.12.1"
    override val decoding: String get() = hardware ?: "non"
    override val lost: Long? get() = player.media().info()?.statistics()?.picturesLost()?.toLong()
    override val shown: Long? get() = player.media().info()?.statistics()?.picturesDisplayed()?.toLong()

    override fun open(url: String) {
        hasPicture = false
        failure = null
        hardware = null
        if (!player.media().play(url)) failure = "flux refusé"
        player.audio().setVolume(VOLUME)
    }

    override fun stop() = player.controls().stop()

    override fun close() {
        player.release()
        log?.release()
        factory.release()
    }

    /** Its pictures come in a memory of its own: they are copied to that of the window. */
    private class Drawing(private val picture: ComposePicture) : BufferFormatCallback, RenderCallback {
        override fun getBufferFormat(sourceWidth: Int, sourceHeight: Int) =
            BufferFormat("RGBA", sourceWidth, sourceHeight, intArrayOf(sourceWidth * PIXEL_BYTES), intArrayOf(sourceHeight))

        override fun newFormatSize(bufferWidth: Int, bufferHeight: Int, displayWidth: Int, displayHeight: Int) = Unit

        override fun allocatedBuffers(buffers: Array<out ByteBuffer>) = Unit

        override fun lock(mediaPlayer: MediaPlayer) = Unit

        override fun unlock(mediaPlayer: MediaPlayer) = Unit

        override fun display(mediaPlayer: MediaPlayer, nativeBuffers: Array<out ByteBuffer>, bufferFormat: BufferFormat, displayWidth: Int, displayHeight: Int) {
            val from = Native.getDirectBufferPointer(nativeBuffers[0])
            val row = bufferFormat.width.toLong() * PIXEL_BYTES
            picture.draw(bufferFormat.width, bufferFormat.height) { address, rowBytes ->
                val to = Pointer(address)
                for (line in 0 until bufferFormat.height.toLong()) {
                    to.getByteBuffer(line * rowBytes, row).put(from.getByteBuffer(line * row, row))
                }
                true
            }
        }
    }

    private companion object {
        const val VOLUME = 40
        const val PIXEL_BYTES = 4
        val HARDWARE = Regex("""Using (.{1,60}?) for hardware decoding""")
    }
}
