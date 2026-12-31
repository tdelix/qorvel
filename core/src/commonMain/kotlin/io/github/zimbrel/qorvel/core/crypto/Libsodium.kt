package io.github.zimbrel.qorvel.core.crypto

import com.ionspin.kotlin.crypto.LibsodiumInitializer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The native library behind this package. Everything here but [SecretBytes] and the list of words needs it loaded. */
internal object Libsodium {
    private val lock = Mutex()

    /** Loads the library, once. It reads a file: callers run it on their I/O context, before their first use. */
    suspend fun load() = lock.withLock {
        if (!LibsodiumInitializer.isInitialized()) LibsodiumInitializer.initialize()
    }
}
