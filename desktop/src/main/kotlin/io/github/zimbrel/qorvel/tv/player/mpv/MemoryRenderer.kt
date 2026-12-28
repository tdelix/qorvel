package io.github.zimbrel.qorvel.tv.player.mpv

import com.sun.jna.CallbackThreadInitializer
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

/**
 * Has mpv draw its pictures in memory, on a thread of its own, at the size they are shown at: what shows them scales them. mpv holds each one
 * until its time, on that thread. A picture nobody shows is still taken from mpv, which waits for it.
 */
internal class MemoryRenderer(private val library: MpvLibrary, mpv: Pointer) : AutoCloseable {
    private class Size(val width: Int, val height: Int)

    private val context: Pointer
    private val due = Semaphore(0)

    // Kept here: JNA lets go of a callback that nothing in Java holds, and mpv would call into nothing.
    private val onUpdate = MpvLibrary.UpdateCallback { due.release() }

    private val lock = Any()
    private var output: PictureOutput? = null
    @Volatile private var size: Size? = null

    /** The last picture is wanted again, at another size or on another output. */
    @Volatile private var isWantedAgain = false
    @Volatile private var isClosed = false

    @Volatile var pictures = 0L
        private set

    private val drawing: Thread

    /** mpv has a picture of the stream under way: asked again before that, it would draw black. On the thread that draws alone. */
    private var hasPicture = false

    init {
        val type = Memory(8).apply { setString(0, "sw") }
        val created = PointerByReference()
        val result = library.mpv_render_context_create(created, mpv, parameters(API_TYPE to type))
        if (result < 0) throw MpvFailedException(library.mpv_error_string(result))
        context = created.value
        // The threads of mpv that call it stay known to Java, rather than be made known again for each picture.
        Native.setCallbackThreadInitializer(onUpdate, CallbackThreadInitializer(true, false, "mpv-update"))
        library.mpv_render_context_set_update_callback(context, onUpdate, null)
        drawing = thread(name = "mpv-pictures", isDaemon = true, block = ::drawAll)
    }

    fun setOutput(output: PictureOutput?) {
        synchronized(lock) { this.output = output }
        wantAgain()
    }

    fun setSize(width: Int?, height: Int?) {
        size = if (width == null || height == null || width <= 0 || height <= 0) null else Size(width, height)
        wantAgain()
    }

    private fun wantAgain() {
        isWantedAgain = true
        due.release()
    }

    override fun close() {
        isClosed = true
        due.release()
        drawing.join()
    }

    private fun drawAll() {
        val place = Place()
        try {
            while (true) {
                due.acquire()
                due.drainPermits()
                if (isClosed) return
                val isNew = library.mpv_render_context_update(context) and NEW_PICTURE != 0L
                val isAgain = isWantedAgain
                if (isNew || isAgain) draw(place, isNew)
            }
        } finally {
            library.mpv_render_context_set_update_callback(context, null, null)
            library.mpv_render_context_free(context)
        }
    }

    private fun draw(place: Place, isNew: Boolean) {
        val size = size
        if (isNew) pictures++
        if (isNew) hasPicture = true else if (size == null) hasPicture = false
        synchronized(lock) {
            val output = output
            if (output == null || size == null) {
                // Not shown, but taken: mpv would wait for it, then count it as lost.
                if (isNew) library.mpv_render_context_render(context, place.nowhere)
                return
            }
            isWantedAgain = false
            if (!hasPicture) return
            output.draw(size.width, size.height) { address, rowBytes ->
                library.mpv_render_context_render(context, place.at(size, address, rowBytes)) >= 0
            }
        }
    }

    /** The parameters of a picture, in memory kept from one to the next. */
    private class Place {
        private val dimensions = Memory(8)
        private val format = Memory(8).apply { setString(0, "rgb0") }
        private val stride = Memory(8)
        private val skip = Memory(4).apply { setInt(0, 1) }
        private val somewhere = parameters(SW_SIZE to dimensions, SW_FORMAT to format, SW_STRIDE to stride, SW_POINTER to Pointer.NULL)

        // With a size, which the older ones look at before anything else.
        val nowhere = parameters(SKIP_RENDERING to skip, SW_SIZE to Memory(8).apply { setLong(0, 1L or (1L shl 32)) })

        fun at(size: Size, address: Long, rowBytes: Int): Pointer {
            dimensions.setInt(0, size.width)
            dimensions.setInt(4, size.height)
            stride.setLong(0, rowBytes.toLong())
            somewhere.setLong(3 * PARAMETER_BYTES + PARAMETER_DATA, address)
            return somewhere
        }
    }

    private companion object {
        const val API_TYPE = 1
        const val SKIP_RENDERING = 13
        const val SW_SIZE = 17
        const val SW_FORMAT = 18
        const val SW_STRIDE = 19
        const val SW_POINTER = 20

        const val NEW_PICTURE = 1L

        /** An `mpv_render_param`: its type, 4 bytes and 4 of padding, and a pointer to its value. */
        const val PARAMETER_BYTES = 16L
        const val PARAMETER_DATA = 8L

        /** An array of them, ended by one of zeros. */
        fun parameters(vararg values: Pair<Int, Pointer?>): Parameters = Parameters(values.toList())
    }

    /** The values stay as long as the array that points to them. */
    private class Parameters(private val values: List<Pair<Int, Pointer?>>) : Memory((values.size + 1) * PARAMETER_BYTES) {
        init {
            clear()
            values.forEachIndexed { index, (type, value) ->
                setInt(index * PARAMETER_BYTES, type)
                setPointer(index * PARAMETER_BYTES + PARAMETER_DATA, value)
            }
        }
    }
}
