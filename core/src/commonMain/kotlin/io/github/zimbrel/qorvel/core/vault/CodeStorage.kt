package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.sha256
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.seconds

/** What a storage said of a change of the words. */
internal enum class CodeOnStorage {
    /** The vault is found with the new words, and no longer with the former ones. */
    TAKEN,

    /** Nothing changed: the former words are not those that the storage knows. */
    REFUSED,

    /** Nothing changed, as another keyring came first: the vault is found with the former words still. */
    FORMER_STAY,

    /** It did not answer, and may have taken it or be about to. */
    UNKNOWN,
}

/**
 * The storage of the vault, at [origin] as `format-v1.md` § 2 writes it, that is to know the vault by its new words. [IllegalArgumentException] when that is
 * no origin. The storage is shown the token of the former words and given the hash of the new one: no word, nor any key, leaves the device.
 */
class CodeStorage(private val storage: RecoveryStorage, origin: String) {
    private val origin = StorageOrigin(origin)

    /**
     * Has every device but those [staying] in [held] refused from now on. Null once it is so, with [held] in force there still; otherwise what becomes of the change:
     * [WordsCheck.UNANSWERED] may be asked again.
     */
    internal suspend fun keepOnly(held: Keyring, staying: Set<Identifier>, former: RecoveryKeys): WordsCheck? {
        val token = tokenOf(former)
        try {
            val kept = answerOf { storage.keepOnly("${held.vault}", staying.mapTo(HashSet()) { "$it" }, held.version, held.hash, noise = null, token) }
            return when {
                kept == null -> WordsCheck.UNANSWERED
                kept is KeptDevices.Done && kept.inForce.contentEquals(held.hash) -> null
                kept == KeptDevices.StorageTooOld -> WordsCheck.STORAGE_TOO_OLD
                // It knew the former words, but has another keyring.
                else -> WordsCheck.FORMER_STAY
            }
        } finally {
            token.fill(0)
        }
    }

    /** Puts [next] in force after the version [expected], with the token of [new] in the place of that of [former]: both or neither. */
    internal suspend fun change(vault: Identifier, expected: Long, next: ByteArray, former: RecoveryKeys, new: RecoveryKeys): CodeOnStorage {
        val formerToken = tokenOf(former)
        val newToken = tokenOf(new)
        try {
            val isTaken = answerOf { storage.changeCode("$vault", expected, next, formerToken, sha256(newToken)) }
            if (isTaken == true) return CodeOnStorage.TAKEN
            // An answer may have been lost, that of a former try too: the former token is unknown since.
            val found = answerOf { Found(storage.findVault(newToken)) } ?: return CodeOnStorage.UNKNOWN
            return when {
                found.vault == "$vault" -> CodeOnStorage.TAKEN
                isTaken == null -> CodeOnStorage.UNKNOWN
                else -> if (answerOf { Found(storage.findVault(formerToken)) }?.vault == "$vault") CodeOnStorage.FORMER_STAY else CodeOnStorage.REFUSED
            }
        } finally {
            formerToken.fill(0)
            newToken.fill(0)
        }
    }

    private class Found(val vault: String?)

    private fun tokenOf(words: RecoveryKeys): ByteArray = words.storeToken(origin).use { secret -> secret.read { it.copyOf() } }

    /** Null when the storage did not answer in time, or not as it should. */
    private suspend fun <T : Any> answerOf(ask: suspend () -> T): T? = try {
        withTimeout(ANSWER_TIMEOUT) { ask() }
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    private companion object {
        val ANSWER_TIMEOUT = 30.seconds
    }
}
