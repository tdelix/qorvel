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

/** This result, after [write] ran with the clock if one was issued. */
internal suspend fun HlcResult.alsoIssued(write: suspend (Hlc) -> Unit): HlcResult = also { if (it is HlcResult.Issued) write(it.hlc) }

/**
 * The hybrid logical clock of this device: TV boxes often lose the time. Every value it issues is
 * strictly greater than the previous one, across restarts too: the last value is saved before it is
 * returned. It issues nothing while the device clock reads earlier than [buildTime].
 */
class HybridLogicalClock(
    private val device: DeviceIdentity,
    private val clock: Clock,
    private val buildTime: Instant,
    private val store: LastHlcStore,
) {
    /** For the tests, where nothing else names the device: the app has one [DeviceIdentity], which the vault changes. */
    internal constructor(deviceId: String, clock: Clock, buildTime: Instant, store: LastHlcStore) : this(DeviceIdentity(deviceId), clock, buildTime, store)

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
        HlcStep.refusal(physical, buildTime.toEpochMilliseconds())?.let { return@withLock it }
        if (!loaded) {
            last = store.load()
            loaded = true
        }
        HlcStep.next(physical, listOfNotNull(last, remote), device.id).also { result ->
            if (result is HlcResult.Issued) {
                store.save(result.hlc)
                last = result.hlc
            }
        }
    }
}
