package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.seconds

/** How adding a device with the 24 words ended. But for [Done], nothing is written on this device. */
sealed interface JoinOutcome {
    /** The device is of the vault. [deviceToken] is what it shows the storage from now on; the caller keeps it. */
    class Done(val deviceToken: String) : JoinOutcome {
        override fun toString(): String = "Done(hidden)"
    }

    data class WrongWords(val fault: WordsFault) : JoinOutcome

    /** What was given is no origin of a storage, or one where the token of the words would cross the network in clear. */
    data object UnusableOrigin : JoinOutcome

    /** The storage knows no vault of these words. */
    data object UnknownWords : JoinOutcome

    /** The storage has a vault for them, but its keyrings are not those that these words sign. */
    data object NotTheVault : JoinOutcome

    /** The storage already has a device of this identifier, which this device has no token for. */
    data object DeviceKnown : JoinOutcome

    /** This device could not be put in the vault: the reason is that of [RestoreOutcome]. */
    data class Refused(val why: RestoreOutcome) : JoinOutcome
}

/**
 * Adds this device to the vault of a storage with the 24 words and the origin of the storage, with no other device at hand (`format-v1.md` § 2 and § 8).
 *
 * The words never leave the device, nor any key derived from them but the token of this one storage, which the storage keeps the hash of and which is
 * shown to no other. The keyrings the storage gives are checked as any device that holds nothing checks them: from the last that the words signed, version
 * after version. Nothing is written here until the storage has taken the keyring that adds this device. Nothing is logged.
 */
class JoinByWords(private val household: HouseholdVault, private val ioContext: CoroutineContext) {

    /** [words] as typed; [origin] as `format-v1.md` writes it. */
    suspend fun join(storage: RecoveryStorage, origin: String, words: String, description: DeviceDescription): JoinOutcome {
        withContext(ioContext) { Libsodium.load() }
        val typed = RecoveryCode.read(words)
        if (typed !is RecoveryCode.Reading.Valid) return JoinOutcome.WrongWords(checkNotNull(typed.fault()))
        val keys = typed.entropy.use(RecoveryKeys::of)
        val token = try {
            val storageOrigin = origin.takeIf(::isSafeOrigin)?.let { runCatching { StorageOrigin(it) }.getOrNull() } ?: return JoinOutcome.UnusableOrigin.also { keys.close() }
            keys.storeToken(storageOrigin).use { secret -> secret.read { it.copyOf() } }
        } catch (e: Throwable) {
            keys.close()
            throw e
        }
        try {
            return joinWith(storage, token, keys, description)
        } finally {
            token.fill(0)
            keys.close()
        }
    }

    private suspend fun joinWith(storage: RecoveryStorage, token: ByteArray, keys: RecoveryKeys, description: DeviceDescription): JoinOutcome {
        when (household.state()) {
            VaultState.NONE -> Unit
            VaultState.KEYS_NOT_KEPT -> return JoinOutcome.Refused(RestoreOutcome.KEYS_NOT_KEPT)
            else -> return JoinOutcome.Refused(RestoreOutcome.HAS_VAULT)
        }
        val vault = storage.findVault(token) ?: return JoinOutcome.UnknownWords
        val vaultId = Identifier.parse(vault) ?: return JoinOutcome.NotTheVault
        val deviceToken = storage.addDevice(vault, household.deviceName, token) ?: return JoinOutcome.DeviceKnown
        val found = foundKeyring(storage, vault, vaultId, deviceToken, keys) ?: return JoinOutcome.NotTheVault
        found.use {
            val outcome = household.restore(
                found,
                keys,
                description,
                revoked = emptyMap(),
                write = { keep -> keep(); true },
                // A request that hangs would hold the vault of this device for as long: it is given the time of a request, not more.
                publish = { next -> withTimeout(PUBLISH_TIMEOUT) { storage.swapKeyring(vault, found.version, next, token) } },
            )
            return if (outcome == RestoreOutcome.RESTORED) JoinOutcome.Done(deviceToken) else JoinOutcome.Refused(outcome)
        }
    }

    /**
     * The keyring in force, read from the last one that the words signed (version 1, or a change of code) up, each checked against the one before.
     * Null when none of them was signed by the words, or when one that follows does not follow.
     */
    private suspend fun foundKeyring(storage: RecoveryStorage, vault: String, vaultId: Identifier, deviceToken: String, keys: RecoveryKeys): Keyring? {
        val inForce = storage.keyring(vault, deviceToken, null) ?: return null
        var start: Keyring? = null
        var version = inForce.version
        while (start == null && version >= 1) {
            val bytes = (if (version == inForce.version) inForce else storage.keyring(vault, deviceToken, version))?.bytes ?: return null
            start = try {
                Keyring.openWithWords(bytes, vaultId, keys)
            } catch (_: RefusedBytesException) {
                null
            }
            if (start == null) version--
        }
        var current = start ?: return null
        val reader = keys.sealingPair().use { pair -> KeyringReader(Identifier.RECOVERY, pair.privateKey) }
        try {
            while (current.version < inForce.version) {
                val bytes = storage.keyring(vault, deviceToken, current.version + 1)?.bytes ?: return null.also { current.close() }
                val next = try {
                    current.openNext(bytes, reader)
                } catch (_: RefusedBytesException) {
                    null
                }
                current.close()
                current = next ?: return null
            }
        } finally {
            reader.privateKey.close()
        }
        return current
    }

    /** A token that crosses the network is shown over TLS, or to this very machine. */
    private fun isSafeOrigin(origin: String): Boolean =
        origin.startsWith("https://") || LOOPBACK.any { origin == "http://$it" || origin.startsWith("http://$it:") }

    private companion object {
        val LOOPBACK = listOf("127.0.0.1", "localhost", "[::1]")
        val PUBLISH_TIMEOUT = 30.seconds
    }
}
