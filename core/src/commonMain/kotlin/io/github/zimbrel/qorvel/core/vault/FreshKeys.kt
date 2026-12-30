package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import kotlin.concurrent.Volatile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the words of a vault give, for whoever just wrote them down to put that vault on a storage without typing them. They open no other one. They are in memory
 * alone: whoever has them keeps them neither in a saved state nor in a log, and [close] wipes them.
 */
interface FreshKeys : AutoCloseable

/** Those of [keys], which are theirs to close. */
internal class MadeKeys(private val keys: RecoveryKeys) : FreshKeys {
    private val using = Mutex()

    @Volatile
    private var isClosed = false

    /** For what goes on to its end though these are closed meanwhile; null once they are. The caller closes it. */
    suspend fun copy(): RecoveryKeys? = try {
        using.withLock { if (isClosed) null else keys.copy() }
    } finally {
        // Closed meanwhile: they were still in use then.
        if (isClosed) wipe()
    }

    override fun close() {
        isClosed = true
        wipe()
    }

    /** Leaves it to [copy] while it runs. */
    private fun wipe() {
        if (using.tryLock()) {
            keys.close()
            using.unlock()
        }
    }

    override fun toString(): String = "FreshKeys(hidden)"
}
