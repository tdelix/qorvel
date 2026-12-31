package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.publicKeys
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.GrowingWait
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.sync.isReadInPart
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Whether the 24 words of the vault may stand for a forgotten PIN on this device. */
enum class WordsForPinState {
    /** There is no vault here. */
    NO_VAULT,

    /** They may be asked for. */
    ASKED,

    /** The system does not keep the keys of this device this time: whether they open its vault is not known, and may be once it starts again. */
    KEYS_NOT_KEPT,

    /** This device does not open its vault. */
    UNREADABLE,

    /** Its storage does not know this device any more: the words may have been changed since, which it would not be told. */
    REMOVED,

    /** What the others wrote is not all here, other words perhaps among it. */
    IN_PART,
}

/** What the words of a vault give, as typed for a forgotten PIN. */
sealed interface WordsForPinAttempt {
    /** They are those of the vault: [pass] gives a new PIN to one profile. */
    class Right(val pass: WordsPass) : WordsForPinAttempt

    /** They are not, and nothing says more: neither whether they go together, nor of which one it comes. [wait] is how long the next try has to wait, zero when it does not. */
    data class Wrong(val wait: Duration) : WordsForPinAttempt

    /** Not looked at, right or wrong: the next try is in [left]. */
    data class Waiting(val left: Duration) : WordsForPinAttempt

    /** Nor were they: they are not asked for any more, for what [state] says. */
    data class NotAsked(val state: WordsForPinState) : WordsForPinAttempt
}

/**
 * The 24 words of the vault in place of a forgotten PIN: they are held against the public keys of the vault that this device has, with nothing asked of anybody, and nothing of the vault changes.
 * They are kept nowhere.
 *
 * Wrong ones cost the wait of [GrowingWait], one for the whole device whatever the profile, counted in [elapsed], the time since the device started, its sleep included. It goes on after a restart.
 */
class WordsForPin(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    clock: Clock,
    private val elapsed: () -> Duration,
    private val ioContext: CoroutineContext,
) {
    private val settings = DeviceSettingStore(database, clock)

    suspend fun state(): WordsForPinState = when (household.state()) {
        VaultState.NONE -> WordsForPinState.NO_VAULT
        // It says nothing of whether there is one.
        VaultState.KEYS_NOT_KEPT -> if (withContext(ioContext) { database.vaultQueries.selectOne().executeAsOneOrNull() } == null) WordsForPinState.NO_VAULT else WordsForPinState.KEYS_NOT_KEPT
        VaultState.UNREADABLE -> WordsForPinState.UNREADABLE
        VaultState.OPEN -> when {
            household.storage()?.isRefused == true -> WordsForPinState.REMOVED
            withContext(ioContext) { database.transactionWithResult { isReadInPart(database) } } -> WordsForPinState.IN_PART
            else -> WordsForPinState.ASKED
        }
    }

    /** How long none are taken, zero when they are. */
    suspend fun waitLeft(): Duration = withContext(ioContext) { database.transactionWithResult { left(tries()) } }

    /** Whether [typed] are the words of the vault, for a new PIN of profile [profileId]. */
    suspend fun attempt(profileId: String, typed: String): WordsForPinAttempt {
        state().let { if (it != WordsForPinState.ASKED) return WordsForPinAttempt.NotAsked(it) }
        val refused = withContext(ioContext) {
            Libsodium.load()
            database.transactionWithResult { countTry() }
        }
        if (refused is WordsForPinAttempt.Waiting) return refused
        val code = RecoveryCode.read(typed) as? RecoveryCode.Reading.Valid ?: return refused
        return code.entropy.use { entropy ->
            val vault = household.open() ?: return WordsForPinAttempt.NotAsked(WordsForPinState.UNREADABLE)
            vault.use {
                untilDone(ioContext) {
                    val keys = RecoveryKeys.of(entropy).use { it.publicKeys() }
                    if (!keys.sameAs(vault.keyring.body.recovery)) return@untilDone refused
                    settings.remove(TRIES)
                    WordsForPinAttempt.Right(WordsPass(profileId, vault.keyring.vault.toByteArray(), keys.sealingKey, keys.signingKey))
                }
            }
        }
    }

    /** Counts a try as wrong before its words are looked at: stopping the app meanwhile gives no free one. Returns what to answer unless they are right. In a transaction. */
    private fun countTry(): WordsForPinAttempt {
        val before = tries()
        val left = left(before)
        if (left > Duration.ZERO) return WordsForPinAttempt.Waiting(left)
        val failures = before.failures + 1
        val wait = GrowingWait.after(failures)
        keep(Tries(failures, if (wait > Duration.ZERO) elapsed() + wait else null))
        return WordsForPinAttempt.Wrong(wait)
    }

    /** What is left of the wait of [tries]. Once over it is forgotten, for the next restart not to bring it back. In a transaction. */
    private fun left(tries: Tries): Duration {
        val now = elapsed()
        val until = tries.until ?: return Duration.ZERO
        val end = GrowingWait.endOf(tries.failures, until, now)
        val left = (end - now).coerceAtLeast(Duration.ZERO)
        if (left == Duration.ZERO) keep(Tries(tries.failures, null)) else if (end != until) keep(Tries(tries.failures, end))
        return left
    }

    private fun tries(): Tries = settings.get(TRIES)?.split(' ')?.let { kept -> Tries(kept[0].toLong(), kept.getOrNull(1)?.toLong()?.milliseconds) } ?: Tries(0, null)

    private fun keep(tries: Tries) = settings.put(TRIES, listOfNotNull(tries.failures, tries.until?.inWholeMilliseconds).joinToString(" "))

    private class Tries(val failures: Long, val until: Duration?)

    private companion object {
        /** Of this device alone: how many wrong ones in a row, then until when none are taken. Nothing of what was typed. */
        const val TRIES = "vault_words_tries"
    }
}
