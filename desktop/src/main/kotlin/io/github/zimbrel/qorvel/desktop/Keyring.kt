package io.github.zimbrel.qorvel.desktop

import java.io.IOException

/**
 * The key store of the system the user is signed in to. Blocking, and slow when the system asks the user something: never called on the
 * thread of the window. Both calls fail with a [KeyringException] when the store does not answer, which says nothing of what it holds.
 */
interface Keyring {

    /**
     * The key kept under [name], or null when the store answers that it holds none. [mayAsk]: whether the system may ask the user to unlock
     * the store; a locked one is a failure otherwise.
     */
    fun read(name: String, mayAsk: Boolean): ByteArray?

    /** Keeps [key] under [name], in place of what was there. Nothing is asked of the user: a locked store is a failure. */
    fun write(name: String, key: ByteArray)
}

/** The key store did not do what it was asked. Says why, and never what it holds. */
class KeyringException(val reason: Reason) : IOException("the key store of the system: ${reason.words}") {
    enum class Reason(internal val words: String) {
        ABSENT("there is none"),
        LOCKED("it is locked"),
        REFUSED("it was not unlocked"),
        FAILED("it did not answer"),
        ALTERED("what it holds is not the key"),
        EMPTIED("it no longer holds the key"),
    }
}

/** A system whose key store is not used. */
object NoKeyring : Keyring {
    override fun read(name: String, mayAsk: Boolean): ByteArray? = throw KeyringException(KeyringException.Reason.ABSENT)

    override fun write(name: String, key: ByteArray): Unit = throw KeyringException(KeyringException.Reason.ABSENT)
}

/** The key store of the system named [os]. */
fun systemKeyring(os: String = System.getProperty("os.name").orEmpty()): Keyring =
    if (os.startsWith("Linux", ignoreCase = true)) SecretServiceKeyring() else NoKeyring
