package io.github.zimbrel.qorvel.server.sync

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

/**
 * What the requests may hold in memory together, [bytes] in all: pages of the journal are held whole, an attachment by chunks ([STREAM_BYTES] whatever its size). It is the guard, not
 * what keeps the memory in bounds: the server stops when its memory runs out. A request that finds no room waits for those before it to end, [patience] at most.
 */
class MemoryBudget(private val bytes: Long = Runtime.getRuntime().maxMemory() * 45 / 100, private val patience: Duration = 20.seconds) {
    private var held = 0L

    /** What [body] gives while [size] bytes are counted as held; null, and [body] not run, when there was no room in time. More than the whole budget counts as the whole. */
    suspend fun <T : Any> holding(size: Long, body: suspend () -> T): T? {
        val counted = size.coerceIn(0, bytes)
        val start = TimeSource.Monotonic.markNow()
        while (!take(counted)) {
            if (start.elapsedNow() >= patience) return null
            delay(50.milliseconds)
        }
        try {
            return body()
        } finally {
            give(counted)
        }
    }

    @Synchronized
    private fun take(size: Long): Boolean = (held + size <= bytes).also { if (it) held += size }

    @Synchronized
    private fun give(size: Long) {
        held -= size
    }
}
