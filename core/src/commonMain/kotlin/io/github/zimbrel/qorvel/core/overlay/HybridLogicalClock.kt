package io.github.zimbrel.qorvel.core.overlay

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Instant

/** Where the clock keeps the last value it issued, so that a restart never issues a smaller one. */
interface LastHlcStore {
    suspend fun load(): Hlc?

    suspend fun save(hlc: Hlc)
}

/** What the clock answers: a new value, or a refusal the caller shows rather than an exception. */
sealed interface HlcResult {
    data class Issued(val hlc: Hlc) : HlcResult

    /** The device clock reads earlier than the build: many boxes boot in 1970 before NTP. Nothing may be written. */
    data class ClockBeforeBuild(val nowMillis: Long, val buildMillis: Long) : HlcResult

    /**
     * No greater value fits the format: a value seen at [Hlc.MAX_PHYSICAL_MILLIS] with the highest
     * counter (only a forged or corrupt remote value gets there), or a device clock beyond that
     * time. Nothing may be written.
     */
    data object Exhausted : HlcResult
}

/** This result, after [write] ran with the clock if one was issued. */
internal suspend fun HlcResult.alsoIssued(write: suspend (Hlc) -> Unit): HlcResult = also { if (it is HlcResult.Issued) write(it.hlc) }

/**
 * The hybrid logical clock of this device: TV boxes often lose the time. Every value it issues is
 * strictly greater than the previous one, across restarts too: the last value is saved before it is
 * returned. It issues nothing while the device clock reads earlier than [buildTime].
 */
class HybridLogicalClock(
    private val deviceId: String,
    private val clock: Clock,
    private val buildTime: Instant,
    private val store: LastHlcStore,
) {
    private val mutex = Mutex()
    private var loaded = false
    private var last: Hlc? = null

    /**
     * A new value for a local write.
     *
     * @throws IllegalStateException or any error of the [LastHlcStore]: a value the store could not
     *   read or save is never returned.
     */
    suspend fun now(): HlcResult = issue(remote = null)

    /**
     * A new value after seeing [remote], written by another device. The clock follows the highest
     * value seen with no bound: a refused far-ahead value would still win the merge,
     * and every later local write would lose to it.
     *
     * @throws IllegalStateException or any error of the [LastHlcStore], as [now].
     */
    suspend fun receive(remote: Hlc): HlcResult = issue(remote)

    private suspend fun issue(remote: Hlc?): HlcResult = mutex.withLock {
        val physical = clock.now().toEpochMilliseconds()
        val build = buildTime.toEpochMilliseconds()
        if (physical < build) return@withLock HlcResult.ClockBeforeBuild(physical, build)
        if (physical > Hlc.MAX_PHYSICAL_MILLIS) return@withLock HlcResult.Exhausted
        if (!loaded) {
            last = store.load()
            loaded = true
        }
        val next = advance(physical, listOfNotNull(last, remote)) ?: return@withLock HlcResult.Exhausted
        store.save(next)
        last = next
        HlcResult.Issued(next)
    }

    /**
     * The standard HLC step: the highest of the physical time and the [seen] times; the counter
     * restarts at zero on a new time, or goes one past the highest counter seen at that time.
     * `null` when no greater value fits the format.
     */
    private fun advance(physical: Long, seen: List<Hlc>): Hlc? {
        val time = maxOf(physical, seen.maxOfOrNull { it.physicalMillis } ?: physical)
        val counterSeen = seen.filter { it.physicalMillis == time }.maxOfOrNull { it.counter }
        return when {
            counterSeen == null -> Hlc(time, 0, deviceId)
            // A clock frozen for two billion events: step the time rather than overflow the counter.
            counterSeen == Int.MAX_VALUE -> if (time < Hlc.MAX_PHYSICAL_MILLIS) Hlc(time + 1, 0, deviceId) else null
            else -> Hlc(time, counterSeen + 1, deviceId)
        }
    }
}
