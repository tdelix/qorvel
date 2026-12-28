package io.github.zimbrel.qorvel.tv.player.mpv

import com.sun.jna.Pointer
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import kotlin.concurrent.thread

/**
 * One mpv player of the libmpv of the system. It reads no settings of the user, runs no script and writes nothing: neither on the terminal nor
 * in a log, where the address of a stream would go.
 *
 * @param options those of the player, over [QUIET]; one this libmpv does not know is left out.
 * @param observed the properties told as they change.
 */
class NativeMpvCore(
    private val library: MpvLibrary,
    options: Map<String, String>,
    observed: List<String>,
    private val listener: MpvCore.Listener,
) : MpvCore {
    private val mpv: Pointer
    private val renderer: MemoryRenderer?
    private val events: Thread

    @Volatile private var isReleased = false

    init {
        CLibrary.writeNumbersInC()
        mpv = library.mpv_create() ?: throw MpvFailedException("no player")
        renderer = try {
            (QUIET + options).forEach { (name, value) -> library.mpv_set_option_string(mpv, name, value) }
            check(library.mpv_initialize(mpv))
            observed.forEachIndexed { index, name -> check(library.mpv_observe_property(mpv, index + 1L, name, FORMAT_STRING)) }
            // Before any stream: mpv opens its output with the first one, and finds it there or goes without a picture.
            if (options["vo"] == MEMORY_OUTPUT) MemoryRenderer(library, mpv) else null
        } catch (e: MpvFailedException) {
            library.mpv_terminate_destroy(mpv)
            throw e
        }
        events = thread(name = "mpv-events", isDaemon = true, block = ::listen)
    }

    private fun check(result: Int) {
        if (result < 0) throw MpvFailedException(library.mpv_error_string(result))
    }

    override fun command(vararg arguments: String): Boolean = library.mpv_command(mpv, arrayOf(*arguments)) >= 0

    override fun set(property: String, value: String): Boolean = library.mpv_set_property_string(mpv, property, value) >= 0

    override fun get(property: String): String? {
        val text = library.mpv_get_property_string(mpv, property) ?: return null
        return try {
            text.getString(0, "UTF-8")
        } finally {
            library.mpv_free(text)
        }
    }

    override fun setOutput(output: PictureOutput?) {
        renderer?.setOutput(output)
    }

    override val pictures: Long get() = renderer?.pictures ?: 0

    override fun release() {
        if (isReleased) return
        isReleased = true
        library.mpv_wakeup(mpv)
        // Told to end by what it hears itself: it leaves once it is done with it.
        if (Thread.currentThread() !== events) events.join()
        // The renderer first: mpv waits for its pictures to be drawn.
        renderer?.close()
        library.mpv_terminate_destroy(mpv)
    }

    private fun listen() {
        while (!isReleased) {
            val event = read(library.mpv_wait_event(mpv, FOR_EVER)) ?: continue
            if (event == MpvEvent.PictureChanged) renderer?.setSize(get("dwidth")?.toIntOrNull(), get("dheight")?.toIntOrNull())
            if (!isReleased) listener.onEvent(event)
        }
    }

    /** From an `mpv_event`: its type and an error, 4 bytes each, then 8 bytes for its asker, then what it brings. */
    private fun read(event: Pointer): MpvEvent? = when (event.getInt(0)) {
        START_FILE -> MpvEvent.Started(event.getPointer(DATA).getLong(0))
        FILE_LOADED -> MpvEvent.Loaded
        PLAYBACK_RESTART -> MpvEvent.Playing
        VIDEO_RECONFIG -> MpvEvent.PictureChanged
        END_FILE -> event.getPointer(DATA).let { ended ->
            val reason = when (ended.getInt(0)) {
                0 -> EndReason.FINISHED
                2, 3 -> EndReason.STOPPED
                5 -> EndReason.REPLACED_BY_ITS_LIST
                else -> EndReason.FAILED
            }
            MpvEvent.Ended(reason, ended.getInt(4))
        }
        // An `mpv_event_property`: its name, its format, and where its value is.
        PROPERTY_CHANGE -> event.getPointer(DATA).let { property ->
            val value = property.getPointer(DATA).takeIf { property.getInt(8) == FORMAT_STRING }
            MpvEvent.Changed(property.getPointer(0).getString(0), value?.getPointer(0)?.getString(0, "UTF-8"))
        }
        else -> null
    }

    companion object {
        /** The value of `vo` that has the pictures drawn in memory, for a [PictureOutput]. */
        const val MEMORY_OUTPUT = "libmpv"

        /** Some of these scripts came with later versions than others. */
        private val SCRIPTS = listOf("osc", "ytdl", "load-scripts", "load-stats-overlay", "load-console", "load-auto-profiles", "load-select", "load-positioning", "load-commands")

        /** What no player of the app does, whatever plays. */
        val QUIET: Map<String, String> = SCRIPTS.associateWith { "no" } + mapOf(
            "config" to "no",
            "terminal" to "no",
            "msg-level" to "all=no",
            "idle" to "yes",
            "resume-playback" to "no",
            "input-default-bindings" to "no",
            "input-builtin-bindings" to "no",
            "input-vo-keyboard" to "no",
            "osd-level" to "0",
            // Nothing beside the stream is looked for, on the disk or elsewhere.
            "sub-auto" to "no",
            "audio-file-auto" to "no",
            "cover-art-auto" to "no",
            "audio-client-name" to "QorveL",
        )

        private const val FOR_EVER = -1.0
        private const val FORMAT_STRING = 1
        private const val DATA = 16L

        private const val START_FILE = 6
        private const val END_FILE = 7
        private const val FILE_LOADED = 8
        private const val VIDEO_RECONFIG = 17
        private const val PLAYBACK_RESTART = 21
        private const val PROPERTY_CHANGE = 22
    }
}
