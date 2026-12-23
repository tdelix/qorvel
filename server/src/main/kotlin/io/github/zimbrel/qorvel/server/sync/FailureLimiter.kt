package io.github.zimbrel.qorvel.server.sync

import java.time.Clock

/** Refuses an address that failed [max] times within [windowMillis], until its oldest failure leaves the window. */
class FailureLimiter(
    private val max: Int,
    private val windowMillis: Long,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val failures = HashMap<String, ArrayDeque<Long>>()

    /** Seconds to wait when [key] is blocked, else null. */
    @Synchronized
    fun retryAfterSeconds(key: String): Long? {
        val times = recent(key) ?: return null
        if (times.size < max) return null
        return maxOf(1L, (times.first() + windowMillis - clock.millis() + 999) / 1000)
    }

    @Synchronized
    fun recordFailure(key: String) {
        if (failures.size > MAX_KEYS) failures.keys.toList().forEach { recent(it) }
        failures.getOrPut(key) { ArrayDeque() }.addLast(clock.millis())
    }

    private fun recent(key: String): ArrayDeque<Long>? {
        val times = failures[key] ?: return null
        val limit = clock.millis() - windowMillis
        while (times.isNotEmpty() && times.first() <= limit) times.removeFirst()
        if (times.isEmpty()) failures.remove(key)
        return times.takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val MAX_KEYS = 10_000
    }
}
