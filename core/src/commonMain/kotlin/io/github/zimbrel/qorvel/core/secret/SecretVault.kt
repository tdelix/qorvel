package io.github.zimbrel.qorvel.core.secret

import kotlin.coroutines.cancellation.CancellationException

/**
 * Local vault of the provider secrets: credentials, MAC addresses, full M3U addresses, stored under
 * a key per source, plus the encryption of whole database columns (stream and guide addresses).
 *
 * Keys are `<sourceId>/<field>` ([SecretKey]): a key of another shape fails with
 * [IllegalArgumentException]. One value per field, so that [SecretRedactor] masks each credential.
 *
 * Implementations: [CipherSecretVault] (AES-GCM under a data key kept by the Android Keystore, memory-only fallback), and an
 * in-memory test double.
 */
interface SecretVault {

    /** Stores [value] under [key], replacing any previous value. */
    suspend fun put(key: String, value: String)

    /** The value stored under [key], or null when there is none. */
    suspend fun get(key: String): String?

    /** Forgets the value stored under [key]; does nothing when there is none. */
    suspend fun remove(key: String)

    /** Encrypts [plain] for a database column; two calls on the same value give different results. */
    suspend fun encrypt(plain: String): ByteArray

    /**
     * Decrypts what [encrypt] returned. A cipher text this vault did not produce, or one whose key
     * is gone, never decrypts to the plain value; [CipherSecretVault] fails with an
     * exception there, and its callers ask for the secret again.
     */
    suspend fun decrypt(cipher: ByteArray): String

    /**
     * A short text that stands for [plain] without telling it: the same for the same value as long as the key of the vault stays,
     * another under another key. It tells whether a value changed since it was encrypted; without the key, nobody can try values
     * on it.
     */
    suspend fun digest(plain: String): String

    /**
     * The values currently stored, for [SecretRedactor]. Not suspending, and never reads storage:
     * it is called from a log or a crash handler. A credential not yet stored (tried before
     * [put]) or already removed is not in it: whoever logs around it adds it to the redactor's values.
     */
    fun knownValues(): Set<String>
}

/** [SecretVault.decrypt], null when the key of [cipher] is gone. */
internal suspend fun SecretVault.decryptOrNull(cipher: ByteArray): String? = try {
    decrypt(cipher)
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
