package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toKotlinInstant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Where the key of this PC was found to be. */
enum class KeyPlace {
    /** In the key store of the system, whether or not the file it comes from is erased already. */
    KEYRING,

    /** In the file alone: the system has no key store, or did not open it without a question. */
    FILE,

    /** In the key store alone, which does not give it back: what it sealed waits for it. */
    OUT_OF_REACH,
}

/**
 * The key of the PC in the [keyring] of the system, in a file of [folder] where there is none. Blocking, for as long as the system waits for
 * its user to unlock the store.
 *
 * A key is first a file, and is the file's for as long as there is one. It is copied to the key store, read back from it, and only then
 * noted as being there; the file goes at a later launch, once the store has given the same key again after [SETTLED]: some stores write
 * to the disk after they answer. Cut anywhere, one of the two places holds the key and is the one read.
 *
 * Once the file is gone, the note is what tells a store that is locked, emptied or another one from a PC that never had a key: that is a
 * failure, never "no key", or a new one would take the place of the key that sealed what is there.
 */
class KeyringDeviceKey(folder: Path, private val keyring: Keyring, private val clock: Clock = Clock.System) : DeviceKey {
    private val file = FileDeviceKey(folder.resolve(KEY_FILE))
    private val note = folder.resolve(NOTE_FILE)
    private val found = MutableStateFlow<KeyPlace?>(null)

    /** Null until the key is asked for the first time. */
    val place: StateFlow<KeyPlace?> = found

    override val isInFile get() = place.value == KeyPlace.FILE

    override fun existing(): VaultCipher? = alone { held() }?.let { FileDeviceKey.cipherOf(it) }

    /** A key made since none was seen is kept: nothing is ever replaced. */
    override fun create(): VaultCipher = FileDeviceKey.cipherOf(alone { held() ?: file.draw().also(::copyToKeyring) })

    private fun held(): ByteArray? {
        file.read()?.let { key ->
            copyToKeyring(key)
            return key
        }
        if (!Files.exists(note)) return null
        try {
            val name = noted() ?: throw IOException("the note of the key cannot be read")
            val key = keyring.read(name, mayAsk = true) ?: throw KeyringException(KeyringException.Reason.EMPTIED)
            if (nameOf(key) != name) throw KeyringException(KeyringException.Reason.ALTERED)
            found.value = KeyPlace.KEYRING
            return key
        } catch (e: Exception) {
            found.value = KeyPlace.OUT_OF_REACH
            throw e
        }
    }

    /** Whatever fails leaves [key] in its file, to be copied at another launch. */
    private fun copyToKeyring(key: ByteArray) {
        found.value = try {
            val name = nameOf(key)
            val there = keyring.read(name, mayAsk = false).contentEquals(key)
            if (there && noted() == name) {
                if (clock.now() - Files.getLastModifiedTime(note).toInstant().toKotlinInstant() >= SETTLED) file.delete()
            } else {
                if (!there) keyring.write(name, key)
                if (!keyring.read(name, mayAsk = false).contentEquals(key)) throw KeyringException(KeyringException.Reason.ALTERED)
                FileDeviceKey.writeWhole(note, name.toByteArray())
            }
            KeyPlace.KEYRING
        } catch (_: Exception) {
            KeyPlace.FILE
        }
    }

    /** The name in the note, or null when there is no note or it is not one. */
    private fun noted(): String? = if (Files.exists(note)) String(Files.readAllBytes(note), Charsets.ISO_8859_1).takeIf(NAME::matches) else null

    /** One at a time: a key is never made or moved twice together. No other process is there to do it, see [OnlyInstance]. */
    private fun <T> alone(use: () -> T): T = synchronized(IN_THIS_PROCESS) { use() }

    internal companion object {
        const val KEY_FILE = "device.key"
        const val NOTE_FILE = "device.keyring"

        val SETTLED = 10.minutes

        private val IN_THIS_PROCESS = Any()
        private val NAME = Regex("[0-9a-f]{64}")

        /**
         * What a key is kept under: its own digest, which tells nothing of a random key. The same key is never there twice, another is
         * never replaced, and what is read back is checked against it.
         */
        fun nameOf(key: ByteArray): String =
            MessageDigest.getInstance("SHA-256").run {
                update("qorvel-device-key-name-1".toByteArray())
                digest(key).joinToString("") { "%02x".format(it) }
            }
    }
}

/** Whether the user was told already that the key is in a file: once is enough, whatever the number of launches. */
class KeyNotice(private val file: Path) {
    /** As it was when the window opened: the notice stays for that time, and is not there the next. */
    val due: Boolean = !Files.exists(file)

    /** A note that cannot be written shows the notice again, and nothing else. */
    fun shown() {
        try {
            Files.write(file, ByteArray(0))
        } catch (_: IOException) {
            // Told again next time.
        }
    }
}
