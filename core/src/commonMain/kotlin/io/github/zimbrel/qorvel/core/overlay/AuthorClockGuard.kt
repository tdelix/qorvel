package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Where the guard keeps the skew measured at the last contact with the storage, so that it survives a restart. */
interface ClockSkewStore {
    /** The skew in milliseconds (storage time minus device time), or null before any contact. */
    suspend fun load(): Long?

    suspend fun save(skewMillis: Long)
}

/** The skew, kept in `device_setting` under [KEY]. An unreadable value fails [load] rather than reading as "no contact". */
class DeviceSettingClockSkewStore(
    private val settings: DeviceSettingStore,
    private val ioDispatcher: CoroutineDispatcher,
) : ClockSkewStore {
    override suspend fun load(): Long? = withContext(ioDispatcher) {
        settings.get(KEY)?.let { checkNotNull(it.toLongOrNull()) { "Unreadable clock skew in device_setting" } }
    }

    override suspend fun save(skewMillis: Long) = withContext(ioDispatcher) { settings.put(KEY, skewMillis.toString()) }

    companion object {
        const val KEY = "clock_skew_ms"
    }
}

/** The verdict before a write that other devices will read. */
sealed interface AuthorClock {
    /** The device time is within the limit of the storage's, as measured at the last contact (null: no contact yet). */
    data class Right(val skewMillis: Long?) : AuthorClock

    /** The device time is further than the limit from the storage's: nothing may be written, the user is told "wrong clock". */
    data class Wrong(val skewMillis: Long) : AuthorClock
}

/**
 * The guard of the author of a write: a field written with a device time far in the future would stay stuck
 * there for every device, since the last write wins. Each answer of the storage carries its `Date`: [observe] measures the skew against
 * the device clock at that moment and keeps it. [check] refuses while the kept skew is beyond [limit], online or not: offline, the skew
 * measured at the last contact is the one that applies, since nothing newer is known.
 *
 * It does not look at the clock again after the contact: a device whose time was right at the last contact and is wrong now is not caught
 * until the next one. Before any contact nothing is known and [check] lets the write through.
 */
class AuthorClockGuard(
    private val clock: Clock,
    private val store: ClockSkewStore,
    internal val limit: Duration = 5.minutes,
) {
    private val mutex = Mutex()
    private var loaded = false
    @Volatile
    private var skew: Long? = null

    /** What to add to the time of the device when it is [Wrong][AuthorClock.Wrong], as far as it is known here by now: zero otherwise. */
    internal val correction: Duration get() = skew?.milliseconds?.takeIf { it.absoluteValue > limit } ?: Duration.ZERO

    /** Has what a former launch measured count for [earliest], before the storage is heard from again. False when it cannot be read, which [check] throws. */
    suspend fun load(): Boolean = try {
        check()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** The time of the device, or what the storage makes of it if that is earlier: for what is lost if it is taken for older than it is. */
    fun earliest(): Instant = clock.now().let { minOf(it, it + correction) }

    /** The `Date` header of an answer of the storage, received at [receivedAt] by the clock of the device. */
    suspend fun observe(serverDate: Instant, receivedAt: Instant = clock.now()) = mutex.withLock {
        val measured = serverDate.toEpochMilliseconds() - receivedAt.toEpochMilliseconds()
        skew = measured
        loaded = true
        store.save(measured)
    }

    suspend fun check(): AuthorClock = mutex.withLock {
        if (!loaded) {
            skew = store.load()
            loaded = true
        }
        val kept = skew
        if (kept != null && abs(kept) > limit.inWholeMilliseconds) AuthorClock.Wrong(kept) else AuthorClock.Right(kept)
    }
}

/**
 * The time by [wall], that of the device, put right by what the storage said when it is known to be wrong. It is for what is counted in days here,
 * and dates nothing that the others read.
 */
internal class CorrectedTime(private val wall: Clock, private val guard: AuthorClockGuard) : Clock {
    override fun now(): Instant = wall.now() + guard.correction

    /** The earlier of the two, for what is lost if it is taken for older than it is: the storage may be the one that is wrong. */
    fun earliest(): Instant = minOf(wall.now(), now())
}

/** What an author's write gets: a clock value, the typed "wrong clock", or the refusal of the clock itself. */
sealed interface AuthoredStamp {
    data class Stamped(val hlc: Hlc) : AuthoredStamp

    data class WrongClock(val skewMillis: Long) : AuthoredStamp

    /** The hybrid clock refused (before the build, exhausted). */
    data class Refused(val reason: HlcResult) : AuthoredStamp
}

/** The clock value for a write: the guard first, then the hybrid clock. Nothing is issued, or saved, when the guard says the clock is wrong. */
suspend fun HybridLogicalClock.stampAsAuthor(guard: AuthorClockGuard): AuthoredStamp = when (val verdict = guard.check()) {
    is AuthorClock.Wrong -> AuthoredStamp.WrongClock(verdict.skewMillis)
    is AuthorClock.Right -> when (val result = now()) {
        is HlcResult.Issued -> AuthoredStamp.Stamped(result.hlc)
        else -> AuthoredStamp.Refused(result)
    }
}
