package io.github.zimbrel.qorvel.tv.player.mpv

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import io.github.zimbrel.qorvel.tv.player.EngineLack
import io.github.zimbrel.qorvel.tv.player.EngineMissing

/**
 * What QorveL calls of libmpv, as `mpv/client.h` and `mpv/render.h` declare it: the client API, and the rendering into memory. The library is
 * that of the system; [find] says when there is none.
 */
@Suppress("FunctionName")
interface MpvLibrary : Library {
    fun mpv_client_api_version(): NativeLong

    fun mpv_error_string(error: Int): String

    fun mpv_create(): Pointer?

    fun mpv_initialize(mpv: Pointer): Int

    fun mpv_terminate_destroy(mpv: Pointer)

    fun mpv_set_option_string(mpv: Pointer, name: String, value: String): Int

    fun mpv_command(mpv: Pointer, arguments: Array<String>): Int

    fun mpv_set_property_string(mpv: Pointer, name: String, value: String): Int

    /** To be given back with [mpv_free]. */
    fun mpv_get_property_string(mpv: Pointer, name: String): Pointer?

    fun mpv_free(data: Pointer)

    fun mpv_observe_property(mpv: Pointer, id: Long, name: String, format: Int): Int

    /** An `mpv_event`, good until the next call. */
    fun mpv_wait_event(mpv: Pointer, seconds: Double): Pointer

    fun mpv_wakeup(mpv: Pointer)

    fun mpv_render_context_create(context: PointerByReference, mpv: Pointer, parameters: Pointer): Int

    fun mpv_render_context_set_update_callback(context: Pointer, callback: UpdateCallback?, data: Pointer?)

    fun mpv_render_context_update(context: Pointer): Long

    fun mpv_render_context_render(context: Pointer, parameters: Pointer): Int

    fun mpv_render_context_free(context: Pointer)

    /** Nothing of libmpv may be called from it. */
    fun interface UpdateCallback : Callback {
        fun onUpdate(data: Pointer?)
    }

    companion object {
        /**
         * FFmpeg writes the addresses it opens on the terminal, but for a player that hears it: mpv hears it for the first of its players, and
         * leaves it to itself once that one is gone, whatever plays on.
         */
        private fun silenceFfmpeg(name: String) {
            try {
                NativeLibrary.getInstance(name).getFunction("av_log_set_level").invokeVoid(arrayOf(NOTHING))
            } catch (_: UnsatisfiedLinkError) {
                // It is inside this libmpv, out of reach.
            }
        }

        /** `AV_LOG_QUIET`. */
        const val NOTHING = -8

        /** The first to render into memory: mpv 0.33. */
        const val OLDEST_API = (1L shl 16) or 109

        // The name of a development package, then those of the two versions that distributions carry.
        private val NAMES = listOf("mpv", "libmpv.so.2", "libmpv.so.1")
        private val found: Result<MpvLibrary> by lazy { runCatching(::load) }

        /**
         * Loads the libmpv of the system, once. Fails with an [MpvMissingException] when it has none that will do, with an [MpvFailedException]
         * when the one it has does not load, or when nothing can be called from Java: JNA first writes its native part on the disk, which may be full or let nothing run from it.
         */
        fun find(): MpvLibrary = found.getOrThrow()

        private fun load(): MpvLibrary {
            try {
                check(Native.POINTER_SIZE > 0)
            } catch (_: LinkageError) {
                throw MpvFailedException("libmpv cannot be called from here")
            }
            val refusals = mutableListOf<String>()
            val library = NAMES.firstNotNullOfOrNull { name ->
                try {
                    Native.load(name, MpvLibrary::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")).also { silenceFfmpeg(name) }
                } catch (e: LinkageError) {
                    // Not to be told: JNA says where it looked, which names the folders of the user.
                    refusals += e.message.orEmpty()
                    null
                }
            } ?: throw if (refusals.any(::isThere)) MpvFailedException("libmpv is there, but cannot be loaded") else MpvMissingException(null)
            val api = library.mpv_client_api_version().toLong()
            if (api < OLDEST_API) throw MpvMissingException("${api shr 16}.${api and 0xFFFF}")
            return library
        }

        /**
         * Whether a libmpv was found that could not be loaded, by the [refusal] of JNA. Each of its lines that comes of the system begins with
         * the file it is about, whatever the language: that of a libmpv found has its folder; another library is one that a libmpv found needs.
         */
        internal fun isThere(refusal: String): Boolean = refusal.lines().any { line ->
            val file = line.substringBefore(": ", "")
            file.isNotEmpty() && ' ' !in file && ('/' in file || !file.startsWith("libmpv"))
        }
    }
}

/** The system has no libmpv, or one too old: [oldApi] is then the version of its client API. */
class MpvMissingException(val oldApi: String?) : Exception(if (oldApi == null) "libmpv is not installed" else "libmpv is too old (client API $oldApi)"), EngineMissing {
    override val lack get() = if (oldApi == null) EngineLack.ABSENT else EngineLack.TOO_OLD
}

/** libmpv does not start, or cannot be called; [message] is a fixed text, without an address nor a folder. */
class MpvFailedException(message: String) : Exception(message), EngineMissing {
    override val lack get() = EngineLack.UNUSABLE
}

/** The part of the C library that libmpv depends on: it refuses to start under a locale that writes numbers with a comma, which Java sets. */
internal interface CLibrary : Library {
    fun setlocale(category: Int, locale: String): String?

    companion object {
        /** `LC_NUMERIC` of Linux. */
        private const val NUMBERS = 1

        fun writeNumbersInC() {
            Native.load("c", CLibrary::class.java).setlocale(NUMBERS, "C")
        }
    }
}
