package io.github.zimbrel.qorvel.server.sync

import java.time.Clock

/** At most [max] requests per key in each window of [windowMillis]; the key is a hash, never a token. */
class RequestLimiter(
    private val max: Int,
    private val windowMillis: Long,
    private val clock: Clock = Clock.systemUTC(),
) {
    private class Window(var start: Long, var count: Int)

    private val windows = LinkedHashMap<String, Window>()
    private var cleanedAt = clock.millis()

    /** Counts one request for [key]; the seconds to wait when it is over the rate, else null. */
    @Synchronized
    fun hit(key: String): Long? {
        val now = clock.millis()
        if (now - cleanedAt >= windowMillis) {
            cleanedAt = now
            windows.entries.removeAll { now - it.value.start >= windowMillis }
        }
        if (windows.size >= MAX_KEYS && key !in windows) windows.remove(windows.keys.first())
        val window = windows.getOrPut(key) { Window(now, 0) }
        if (now - window.start >= windowMillis) {
            window.start = now
            window.count = 0
        }
        if (window.count >= max) return maxOf(1L, (window.start + windowMillis - now + 999) / 1000)
        window.count++
        return null
    }

    /** How many keys are held. */
    @Synchronized
    fun size(): Int = windows.size

    companion object {
        const val MAX_KEYS = 10_000
    }
}
