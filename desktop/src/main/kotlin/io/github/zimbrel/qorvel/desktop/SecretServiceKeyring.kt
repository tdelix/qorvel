package io.github.zimbrel.qorvel.desktop

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.NativeLongByReference
import com.sun.jna.ptr.PointerByReference
import io.github.zimbrel.qorvel.desktop.KeyringException.Reason
import java.util.Base64
import java.util.Timer
import java.util.TimerTask
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The Secret Service of a Linux desktop (GNOME Keyring, KWallet, KeePassXC) through the system's own `libsecret`, which is loaded when it is
 * first needed: a system without it, without a session bus or without a service is a system without a key store.
 *
 * Its search is used rather than its one-call lookup: the lookup answers "nothing" for a key whose unlocking the user refused.
 */
internal class SecretServiceKeyring(private val quiet: Duration = 10.seconds, private val asking: Duration = 5.minutes) : Keyring {

    override fun read(name: String, mayAsk: Boolean): ByteArray? = withService(if (mayAsk) asking else quiet) {
        // Some services do not tell what a locked store holds: nothing found is only true of an open one.
        find(name, mayAsk) ?: if (mayAsk && unlockDefault()) find(name, true) else null
    }

    override fun write(name: String, key: ByteArray) = withService(quiet) { store(name, key) }

    private fun <T> withService(wait: Duration, ask: Call.() -> T): T {
        val libraries = try {
            Libraries.loaded
        } catch (_: LinkageError) {
            throw KeyringException(Reason.ABSENT)
        }
        return Call(libraries, wait).use { it.ask() }
    }

    /** One connection to the service, and the time it is given. Nothing is kept between two: what is locked is asked anew each time. */
    private class Call(libraries: Libraries, wait: Duration) : AutoCloseable {
        private val glib = libraries.glib
        private val objects = libraries.objects
        private val secret = libraries.secret
        private val cancel = libraries.gio.g_cancellable_new()
        private val timer = Timer("keyring-wait", true)
        private var ended = false
        private val service: Pointer

        init {
            timer.schedule(
                object : TimerTask() {
                    override fun run() = synchronized(this@Call) { if (!ended) libraries.gio.g_cancellable_cancel(cancel) }
                },
                wait.inWholeMilliseconds,
            )
            service = try {
                checked { secret.secret_service_open_sync(secret.secret_service_get_type(), null, OPEN_SESSION, cancel, it) } ?: throw KeyringException(Reason.FAILED)
            } catch (e: Exception) {
                stopWaiting()
                throw e
            }
        }

        fun find(name: String, mayAsk: Boolean): ByteArray? {
            val items = withAttributes(name) { attributes -> checked { secret.secret_service_search_sync(service, null, attributes, SEARCH_ALL, cancel, it) } } ?: return null
            try {
                // The unlocked ones come first.
                val item = items.getPointer(0)
                if (secret.secret_item_get_locked(item) != 0) {
                    if (!mayAsk) throw KeyringException(Reason.LOCKED)
                    unlock(item)
                }
                if (checked { secret.secret_item_load_secret_sync(item, cancel, it) } == 0) throw KeyringException(Reason.FAILED)
                val value = secret.secret_item_get_secret(item) ?: throw KeyringException(Reason.FAILED)
                try {
                    return decoded(value)
                } finally {
                    secret.secret_value_unref(value)
                }
            } finally {
                glib.g_list_free_full(items, objects.unref)
            }
        }

        private fun decoded(value: Pointer): ByteArray {
            val length = NativeLongByReference()
            val text = secret.secret_value_get(value, length)?.getByteArray(0, length.value.toInt()) ?: throw KeyringException(Reason.ALTERED)
            return try {
                Base64.getDecoder().decode(text)
            } catch (_: IllegalArgumentException) {
                throw KeyringException(Reason.ALTERED)
            } finally {
                text.fill(0)
            }
        }

        /** Unlocks the store new keys go to; false when it was open, or there is none. */
        fun unlockDefault(): Boolean = withDefault { collection ->
            val locked = collection != null && secret.secret_collection_get_locked(collection) != 0
            if (locked) unlock(collection!!)
            locked
        }

        fun store(name: String, key: ByteArray) {
            // Storing in a store that is locked, or not there yet, would ask the user.
            withDefault { collection ->
                if (collection == null) throw KeyringException(Reason.ABSENT)
                if (secret.secret_collection_get_locked(collection) != 0) throw KeyringException(Reason.LOCKED)
            }
            // As text: what every service keeps as it was given.
            val text = Base64.getEncoder().encode(key)
            val value = Memory(text.size.toLong()).use { memory ->
                memory.write(0, text, 0, text.size)
                secret.secret_value_new(memory, NativeLong(text.size.toLong()), "text/plain").also {
                    memory.clear()
                    text.fill(0)
                }
            }
            try {
                val stored = withAttributes(name) { attributes -> checked { secret.secret_service_store_sync(service, null, attributes, DEFAULT, LABEL, value, cancel, it) } }
                if (stored == 0) throw KeyringException(Reason.FAILED)
            } finally {
                secret.secret_value_unref(value)
            }
        }

        private fun <T> withDefault(use: (Pointer?) -> T): T {
            val collection = checked { secret.secret_collection_for_alias_sync(service, DEFAULT, 0, cancel, it) }
            return try {
                use(collection)
            } finally {
                collection?.let(objects.library::g_object_unref)
            }
        }

        private fun unlock(what: Pointer) {
            val list = glib.g_list_append(null, what)
            try {
                if (checked { secret.secret_service_unlock_sync(service, list, cancel, null, it) } < 1) throw KeyringException(Reason.REFUSED)
            } finally {
                glib.g_list_free(list)
            }
        }

        private fun <T> withAttributes(name: String, use: (Pointer) -> T): T {
            val table = glib.g_hash_table_new_full(objects.hash, objects.equal, objects.free, objects.free)
            glib.g_hash_table_insert(table, glib.g_strdup("xdg:schema"), glib.g_strdup("io.github.zimbrel.qorvel.DeviceKey"))
            glib.g_hash_table_insert(table, glib.g_strdup("name"), glib.g_strdup(name))
            return try {
                use(table)
            } finally {
                glib.g_hash_table_unref(table)
            }
        }

        /** The words of the error are the service's, and are not repeated. */
        private fun <T> checked(call: (PointerByReference) -> T): T {
            val error = PointerByReference()
            val result = call(error)
            error.value?.let {
                glib.g_error_free(it)
                throw KeyringException(Reason.FAILED)
            }
            return result
        }

        private fun stopWaiting() {
            timer.cancel()
            synchronized(this) { ended = true }
            objects.library.g_object_unref(cancel)
        }

        override fun close() {
            objects.library.g_object_unref(service)
            stopWaiting()
        }
    }

    private class Libraries(val glib: GLib, val gio: Gio, val objects: Objects, val secret: LibSecret) {
        companion object {
            /** By the names their packages give them: the bare ones come with the packages of developers only. */
            val loaded: Libraries by lazy {
                Libraries(
                    Native.load("libglib-2.0.so.0", GLib::class.java),
                    Native.load("libgio-2.0.so.0", Gio::class.java),
                    Objects(NativeLibrary.getInstance("libglib-2.0.so.0"), NativeLibrary.getInstance("libgobject-2.0.so.0")),
                    Native.load("libsecret-1.so.0", LibSecret::class.java),
                )
            }
        }
    }

    /** What is called, and what is handed over to be called. */
    private class Objects(glib: NativeLibrary, gobject: NativeLibrary) {
        val library: GObject = Native.load("libgobject-2.0.so.0", GObject::class.java)
        val hash: Pointer = glib.getFunction("g_str_hash")
        val equal: Pointer = glib.getFunction("g_str_equal")
        val free: Pointer = glib.getFunction("g_free")
        val unref: Pointer = gobject.getFunction("g_object_unref")
    }

    private companion object {
        const val DEFAULT = "default"

        /** What the user sees in the manager of their key store. */
        const val LABEL = "QorveL"

        const val OPEN_SESSION = 1 shl 1
        const val SEARCH_ALL = 1 shl 1
    }
}

@Suppress("FunctionName")
internal interface GLib : Library {
    fun g_strdup(text: String): Pointer
    fun g_hash_table_new_full(hash: Pointer, equal: Pointer, freeKey: Pointer, freeValue: Pointer): Pointer
    fun g_hash_table_insert(table: Pointer, key: Pointer, value: Pointer): Int
    fun g_hash_table_unref(table: Pointer)
    fun g_list_append(list: Pointer?, data: Pointer): Pointer
    fun g_list_free(list: Pointer)
    fun g_list_free_full(list: Pointer, free: Pointer)
    fun g_error_free(error: Pointer)
}

@Suppress("FunctionName")
internal interface Gio : Library {
    fun g_cancellable_new(): Pointer
    fun g_cancellable_cancel(cancellable: Pointer)
}

@Suppress("FunctionName")
internal interface GObject : Library {
    fun g_object_unref(instance: Pointer)
}

@Suppress("FunctionName")
internal interface LibSecret : Library {
    fun secret_service_get_type(): NativeLong
    fun secret_service_open_sync(type: NativeLong, busName: String?, flags: Int, cancellable: Pointer, error: PointerByReference): Pointer?
    fun secret_service_search_sync(service: Pointer, schema: Pointer?, attributes: Pointer, flags: Int, cancellable: Pointer, error: PointerByReference): Pointer?
    fun secret_service_store_sync(service: Pointer, schema: Pointer?, attributes: Pointer, collection: String, label: String, value: Pointer, cancellable: Pointer, error: PointerByReference): Int
    fun secret_service_unlock_sync(service: Pointer, objects: Pointer, cancellable: Pointer, unlocked: Pointer?, error: PointerByReference): Int
    fun secret_collection_for_alias_sync(service: Pointer, alias: String, flags: Int, cancellable: Pointer, error: PointerByReference): Pointer?
    fun secret_collection_get_locked(collection: Pointer): Int
    fun secret_item_get_locked(item: Pointer): Int
    fun secret_item_load_secret_sync(item: Pointer, cancellable: Pointer, error: PointerByReference): Int
    fun secret_item_get_secret(item: Pointer): Pointer?
    fun secret_value_new(secret: Pointer, length: NativeLong, contentType: String): Pointer
    fun secret_value_get(value: Pointer, length: NativeLongByReference): Pointer?
    fun secret_value_unref(value: Pointer)
}
