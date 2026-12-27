package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.sync.Outbox
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

/** A PIN as typed. It never prints: what holds one can be logged. */
class Pin private constructor(internal val digits: String) {
    override fun toString(): String = "Pin(hidden)"

    companion object {
        /** How many digits a PIN has. */
        val LENGTH = 4..8

        /** The PIN [digits] make; null when they are too few, too many, or not all from 0 to 9. */
        fun of(digits: String): Pin? = if (digits.length in LENGTH && digits.all { it in '0'..'9' }) Pin(digits) else null
    }
}

/** That the PIN of profile [profileId] was given: nothing else makes one than [ProfilePins]. Whoever holds it decides for how long. */
data class PinPass internal constructor(val profileId: String)

/** What the database keeps of a PIN, to give one to a profile with: of [ProfilePins.secretOf] alone. It never prints. */
class PinSecret internal constructor(internal val hash: ByteArray, internal val salt: ByteArray)

/** What trying a PIN gives. */
sealed interface PinAttempt {
    /** The right one: [pass] opens what it locks. */
    data class Right(val pass: PinPass) : PinAttempt

    /** Not this one. [wait] is how long the next try has to wait, zero when it does not. */
    data class Wrong(val wait: Duration) : PinAttempt

    /** Not looked at, right or wrong: the next try is in [left]. */
    data class Waiting(val left: Duration) : PinAttempt

    /** The profile has no PIN, or is gone. */
    data object NotSet : PinAttempt
}

/**
 * The PINs of the profiles: [ProfileStore] changes them. They are a parental lock, not a protection of what the device holds: whoever
 * can read its files finds so few digits back, whatever the hash.
 *
 * Five wrong tries in a row, then each one more, cost a wait that grows. It is counted in [elapsed], the time since the device started, its sleep
 * included, and never by its clock, which anyone can set. After a restart the wait starts again with the device: nothing then tells how long it
 * was off.
 *
 * [clock] only dates the changes. [hash] makes 32 bytes of a PIN, a salt and a number of rounds, on [ioDispatcher].
 */
class ProfilePins(
    private val database: QorvelDatabase,
    private val clock: Clock,
    private val elapsed: () -> Duration,
    private val ioDispatcher: CoroutineDispatcher,
    private val hash: (ByteArray, ByteArray, Int) -> ByteArray = ::pbkdf2,
) {
    private val queries = database.profileQueries

    suspend fun isSet(profileId: String): Boolean = withContext(ioDispatcher) { stored(profileId)?.hash != null }

    /**
     * Gives profile [profileId], the one in use, its first PIN, which then counts as given. Null, and nothing changes, when it has one already: that
     * one is to be asked for. Any other profile is given its own by [ProfileStore.setPin], which checks who may.
     */
    suspend fun create(profileId: String, pin: Pin): PinPass? = withContext(ioDispatcher) {
        val secret = secretOf(pin)
        database.transactionWithResult {
            val current = ProfileStore(database, clock).currentOrNull()
            if (current == null || current.id != profileId || current.hasPin) return@transactionWithResult null
            val now = clock.now().toEpochMilliseconds()
            Outbox(database).noting(SharedRecord.Profile(profileId), atMillis = now) { queries.setPin(secret.hash, secret.salt, now, profileId) }
            PinPass(profileId)
        }
    }

    /** [pin] as it is kept, with a salt of its own. */
    suspend fun secretOf(pin: Pin): PinSecret = withContext(ioDispatcher) {
        val salt = Uuid.random().toByteArray()
        PinSecret(hash(pin.digits.encodeToByteArray(), salt, ITERATIONS), salt)
    }

    /** How long profile [profileId] takes no PIN, zero when it does. */
    suspend fun waitLeft(profileId: String): Duration = withContext(ioDispatcher) {
        database.transactionWithResult { stored(profileId)?.let { left(profileId, it) } ?: Duration.ZERO }
    }

    /** Whether [pin] is the one of profile [profileId]. */
    suspend fun attempt(profileId: String, pin: Pin): PinAttempt = withContext(ioDispatcher) {
        val stored = stored(profileId)
        if (stored?.hash == null || stored.salt == null) return@withContext PinAttempt.NotSet
        val refused = database.transactionWithResult { countTry(profileId) }
        when {
            refused is PinAttempt.Waiting -> refused
            !hash(pin.digits.encodeToByteArray(), stored.salt, ITERATIONS).contentEquals(stored.hash) -> refused
            else -> database.transactionWithResult {
                // The PIN may have changed meanwhile.
                if (!stored(profileId)?.hash.contentEquals(stored.hash)) return@transactionWithResult refused
                queries.setPinTries(0, null, profileId)
                PinAttempt.Right(PinPass(profileId))
            }
        }
    }

    /**
     * Counts a try as wrong before its PIN is looked at: stopping the app meanwhile, or trying several at once, gives no free one. Returns what
     * to answer unless the PIN is right.
     */
    private fun countTry(profileId: String): PinAttempt {
        val stored = stored(profileId) ?: return PinAttempt.NotSet
        val left = left(profileId, stored)
        if (left > Duration.ZERO) return PinAttempt.Waiting(left)
        val failures = stored.failures + 1
        val wait = waitAfter(failures)
        queries.setPinTries(failures, if (wait > Duration.ZERO) (elapsed() + wait).inWholeMilliseconds else null, profileId)
        return PinAttempt.Wrong(wait)
    }

    private fun stored(profileId: String): StoredPin? = queries.selectPin(profileId, ::StoredPin).executeAsOneOrNull()

    /**
     * What is left of the wait of [stored]. More than its whole length means that the device restarted since: the wait starts again, with the
     * device, on for less time than what has gone by. Once over it is forgotten, for the next restart not to bring it back.
     */
    private fun left(profileId: String, stored: StoredPin): Duration {
        val now = elapsed()
        val until = (stored.waitUntil ?: return Duration.ZERO).milliseconds
        val whole = waitAfter(stored.failures)
        val end = if (until - now > whole) whole else until
        val left = (end - now).coerceAtLeast(Duration.ZERO)
        when {
            left == Duration.ZERO -> queries.setPinTries(stored.failures, null, profileId)
            end != until -> queries.setPinTries(stored.failures, end.inWholeMilliseconds, profileId)
        }
        return left
    }

    /** What the database has of a PIN. Not a data class: its hash never prints. */
    private class StoredPin(val hash: ByteArray?, val salt: ByteArray?, val failures: Long, val waitUntil: Long?)

    private companion object {
        /** A compromise: the slowest boxes make one hash for each try, and no number of them makes up for so few digits. */
        const val ITERATIONS = 10_000

        /** The wrong try that costs the first wait. */
        const val FIRST_WAIT_AT = 5L

        val LONGEST_WAIT = 1.hours

        /** The wait after [failures] wrong tries in a row: one minute, then twice the one before. */
        fun waitAfter(failures: Long): Duration {
            if (failures < FIRST_WAIT_AT) return Duration.ZERO
            return (1.minutes * (1 shl (failures - FIRST_WAIT_AT).coerceAtMost(10).toInt())).coerceAtMost(LONGEST_WAIT)
        }
    }
}
