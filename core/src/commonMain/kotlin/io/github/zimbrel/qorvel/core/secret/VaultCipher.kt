package io.github.zimbrel.qorvel.core.secret

/**
 * Authenticated encryption under one key, for [CipherSecretVault]: the data key, a session key when
 * the Keystore fails, or the device key that encrypts the data key. Blocking; callers run it on their I/O context.
 */
interface VaultCipher {

    /** Encrypts [plain]; two calls on the same bytes give different results. */
    fun seal(plain: ByteArray): ByteArray

    /**
     * Decrypts what [seal] returned. Fails with [UnreadableCipherTextException] for anything else, or under
     * another key; any other exception means that the key could not be used, and says nothing of [sealed].
     */
    fun open(sealed: ByteArray): ByteArray
}

/** A [VaultCipher] under a key the app holds itself, the data key or a session key. */
interface DataCipher : VaultCipher {

    /**
     * What stands for [plain] without telling it: the same for the same bytes under the same key. Nobody can check a guess
     * without the key.
     */
    fun digest(plain: ByteArray): ByteArray
}

/** The key answered: it did not encrypt this, or not this alone. */
class UnreadableCipherTextException : Exception("cipher text not sealed under this key")
