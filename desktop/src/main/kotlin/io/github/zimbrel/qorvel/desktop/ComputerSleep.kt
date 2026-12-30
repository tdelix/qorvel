package io.github.zimbrel.qorvel.desktop

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Follows the sleep of the computer, on a thread of its own, until closed: the session manager of a Linux desktop says it before, and waits for
 * [onSleep] to return, a few seconds at most, through the GIO of the system that the key store is asked by too. Where it cannot be heard, the
 * clock that went on without the app says that the computer slept, once it is awake: [onSleep] then comes late, with [onWake] behind it.
 *
 * @param bus the address of the bus of the session manager, that of the system when null.
 * @param manager its name there; null for any sender.
 */
internal class ComputerSleep(
    private val onSleep: () -> Unit,
    private val onWake: () -> Unit,
    private val clock: Clock = Clock.System,
    private val bus: String? = null,
    private val manager: String? = MANAGER,
) : AutoCloseable {
    @Volatile private var isClosed = false
    @Volatile private var signals: Signals? = null

    /** Told to sleep by the session manager, and not to wake yet. */
    private var isAsleep = false
    private var seen = clock.now()

    /** Whether the session manager waits for this one before the computer sleeps: it is there, and will be heard. */
    @Volatile
    var isAwaited = false
        private set

    init {
        thread(name = "computer-sleep", isDaemon = true) { follow() }
    }

    private fun follow() {
        val its = try {
            Signals(bus, manager, ::told)
        } catch (_: LinkageError) {
            null
        } catch (_: IllegalStateException) {
            null
        }
        signals = its
        isAwaited = its?.hold() == true
        while (!isClosed) {
            its?.hear(waits = isAwaited)
            if (isAwaited) continue
            lookAtTheClock()
            Thread.sleep(CLOCK_STEP.inWholeMilliseconds)
        }
        its?.close()
    }

    private fun told(sleeps: Boolean) {
        if (isClosed || sleeps == isAsleep) return
        isAsleep = sleeps
        seen = clock.now()
        if (sleeps) {
            onSleep()
            // The computer may go.
            signals?.letGo()
        } else {
            onWake()
            isAwaited = signals?.hold() == true
        }
    }

    private fun lookAtTheClock() {
        val now = clock.now()
        val before = seen
        seen = now
        if (isAsleep || now - before < SLEPT_FROM) return
        onSleep()
        onWake()
    }

    override fun close() {
        isClosed = true
        signals?.wake()
    }

    /** The signals of the session manager, heard and answered on the one thread that made this. */
    private class Signals(bus: String?, private val manager: String?, private val told: (sleeps: Boolean) -> Unit) {
        private val context: Pointer = MainLoop.library.g_main_context_new()
        private val connection: Pointer

        /** Held for as long as something calls it. */
        private val heard = object : Bus.Signal {
            override fun onSignal(connection: Pointer?, sender: String?, path: String?, name: String?, signal: String?, values: Pointer?, data: Pointer?) {
                if (values == null || Variants.library.g_variant_get_type_string(values) != "(b)") return
                val value = Variants.library.g_variant_get_child_value(values, 0)
                val sleeps = Variants.library.g_variant_get_boolean(value) != 0
                Variants.library.g_variant_unref(value)
                told(sleeps)
            }
        }

        /** What the session manager waits for, a file, until it is closed; null while there is none. */
        private var held: Int? = null

        init {
            MainLoop.library.g_main_context_push_thread_default(context)
            val address = bus ?: checked { Bus.library.g_dbus_address_get_for_bus_sync(SYSTEM, null, it) }.let { text -> text.getString(0).also { MainLoop.library.g_free(text) } }
            connection = checked { Bus.library.g_dbus_connection_new_for_address_sync(address, AS_CLIENT or OF_A_BUS, null, null, it) }
            Bus.library.g_dbus_connection_signal_subscribe(connection, manager, INTERFACE, "PrepareForSleep", PATH, null, 0, heard, null, null)
        }

        /** Runs what came, after waiting for it if this [waits]. */
        fun hear(waits: Boolean) {
            if (waits) MainLoop.library.g_main_context_iteration(context, 1)
            do {
                val more = MainLoop.library.g_main_context_iteration(context, 0) != 0
            } while (more)
        }

        /** Has the session manager wait for [letGo] before the computer sleeps. Whether it will. */
        fun hold(): Boolean {
            if (manager == null || held != null) return held != null
            val files = PointerByReference()
            held = try {
                val asked = Variants.library.g_variant_new_parsed("('sleep', 'QorveL', 'Closing the stream', 'delay')")
                Variants.library.g_variant_unref(checked { Bus.library.g_dbus_connection_call_with_unix_fd_list_sync(connection, manager, PATH, INTERFACE, "Inhibit", asked, null, 0, ANSWERED_WITHIN_MS, null, files, null, it) })
                files.value?.let { all ->
                    Bus.library.g_unix_fd_list_get(all, 0, null).takeIf { it >= 0 }.also { Objects.library.g_object_unref(all) }
                }
            } catch (_: IllegalStateException) {
                null
            }
            return held != null
        }

        fun letGo() {
            held?.let(Files.library::close)
            held = null
        }

        /** From any thread: [hear] returns. */
        fun wake() = MainLoop.library.g_main_context_wakeup(context)

        fun close() {
            letGo()
            Objects.library.g_object_unref(connection)
            MainLoop.library.g_main_context_pop_thread_default(context)
        }

        /** The words of the error are not repeated. */
        private fun checked(call: (PointerByReference) -> Pointer?): Pointer {
            val error = PointerByReference()
            val result = call(error)
            error.value?.let(MainLoop.library::g_error_free)
            return checkNotNull(result) { "the session manager is out of reach" }
        }
    }

    @Suppress("FunctionName")
    private interface MainLoop : Library {
        fun g_main_context_new(): Pointer
        fun g_main_context_push_thread_default(context: Pointer)
        fun g_main_context_pop_thread_default(context: Pointer)
        fun g_main_context_iteration(context: Pointer, mayBlock: Int): Int
        fun g_main_context_wakeup(context: Pointer)
        fun g_error_free(error: Pointer)
        fun g_free(memory: Pointer)

        companion object {
            val library: MainLoop by lazy { Native.load("libglib-2.0.so.0", MainLoop::class.java) }
        }
    }

    @Suppress("FunctionName")
    private interface Variants : Library {
        fun g_variant_new_parsed(format: String, vararg none: Any?): Pointer
        fun g_variant_get_type_string(value: Pointer): String
        fun g_variant_get_child_value(value: Pointer, index: Long): Pointer
        fun g_variant_get_boolean(value: Pointer): Int
        fun g_variant_unref(value: Pointer)

        companion object {
            val library: Variants by lazy { Native.load("libglib-2.0.so.0", Variants::class.java) }
        }
    }

    @Suppress("FunctionName")
    private interface Objects : Library {
        fun g_object_unref(instance: Pointer)

        companion object {
            val library: Objects by lazy { Native.load("libgobject-2.0.so.0", Objects::class.java) }
        }
    }

    @Suppress("FunctionName", "LongParameterList")
    private interface Bus : Library {
        fun g_dbus_address_get_for_bus_sync(type: Int, cancellable: Pointer?, error: PointerByReference): Pointer?
        fun g_dbus_connection_new_for_address_sync(address: String, flags: Int, observer: Pointer?, cancellable: Pointer?, error: PointerByReference): Pointer?
        fun g_dbus_connection_signal_subscribe(
            connection: Pointer, sender: String?, name: String, signal: String, path: String, argument: String?, flags: Int, heard: Signal, data: Pointer?, free: Pointer?,
        ): Int

        fun g_dbus_connection_call_with_unix_fd_list_sync(
            connection: Pointer, to: String, path: String, name: String, method: String, values: Pointer, type: Pointer?, flags: Int, timeoutMs: Int, files: Pointer?,
            givenFiles: PointerByReference, cancellable: Pointer?, error: PointerByReference,
        ): Pointer?

        fun g_unix_fd_list_get(files: Pointer, index: Int, error: PointerByReference?): Int

        interface Signal : Callback {
            fun onSignal(connection: Pointer?, sender: String?, path: String?, name: String?, signal: String?, values: Pointer?, data: Pointer?)
        }

        companion object {
            val library: Bus by lazy { Native.load("libgio-2.0.so.0", Bus::class.java) }
        }
    }

    private interface Files : Library {
        fun close(file: Int): Int

        companion object {
            val library: Files by lazy { Native.load("c", Files::class.java) }
        }
    }

    companion object {
        private const val MANAGER = "org.freedesktop.login1"
        private const val PATH = "/org/freedesktop/login1"
        private const val INTERFACE = "org.freedesktop.login1.Manager"

        /** `G_BUS_TYPE_SYSTEM`. */
        private const val SYSTEM = 1

        /** `G_DBUS_CONNECTION_FLAGS_AUTHENTICATION_CLIENT` and `_MESSAGE_BUS_CONNECTION`. */
        private const val AS_CLIENT = 1
        private const val OF_A_BUS = 1 shl 3
        private const val ANSWERED_WITHIN_MS = 5_000

        private val CLOCK_STEP = 500.milliseconds

        /** Longer than a computer that is busy keeps a thread from running. */
        private val SLEPT_FROM = 20.seconds
    }
}
