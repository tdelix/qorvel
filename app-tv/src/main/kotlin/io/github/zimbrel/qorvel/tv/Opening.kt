package io.github.zimbrel.qorvel.tv

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * A value opened once in [scope] and shared. A failed opening is not kept: whoever asks next opens again.
 * A caller that leaves stops waiting, never the opening.
 */
class Opening<T>(private val scope: CoroutineScope, private val open: suspend () -> T) {
    private var last: Deferred<T>? = null

    /** The opening under way or done, or a new one. */
    @Synchronized
    private fun current(): Deferred<T> =
        last?.takeUnless { it.isCancelled } ?: scope.async(start = CoroutineStart.LAZY) { open() }.also { last = it }

    /** Opens in the background; a failure is for whoever awaits. */
    fun start() {
        current().start()
    }

    /** Whether the value is there. */
    val isOpen: Boolean
        @Synchronized get() = last?.let { it.isCompleted && !it.isCancelled } == true

    suspend fun await(): T = current().await()

    /**
     * Opens after [first], which runs while nothing is open nor opening: it waits for the opening under way, and
     * those who ask meanwhile wait for both. A value already open, or opened meanwhile, is kept without [first].
     */
    suspend fun reopen(first: suspend () -> Unit) {
        while (true) {
            val (opening, isNew) = synchronized(this) {
                val running = last?.takeUnless { it.isCancelled }
                val next = running ?: scope.async(start = CoroutineStart.LAZY) { first(); open() }.also { last = it }
                next to (running == null)
            }
            if (isNew) {
                opening.await()
                return
            }
            opening.join()
            if (!opening.isCancelled) return
        }
    }
}
