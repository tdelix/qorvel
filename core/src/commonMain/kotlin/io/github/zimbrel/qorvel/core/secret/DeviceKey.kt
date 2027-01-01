package io.github.zimbrel.qorvel.core.secret

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore

/**
 * The key of the device's key store (Android Keystore) that encrypts the vault's data key, and nothing else:
 * each use is slow on old hardware. Blocking; both fail when the store does.
 */
interface DeviceKey {
    /** Whether it is in a file that whoever reads those of the user reads as well, for want of a key store. Known once one of the two below was asked for. */
    val isInFile: Boolean get() = false

    /** A cipher under the stored key, or null when the store answers that it holds none. */
    fun existing(): VaultCipher?

    /** Creates the key, replacing any previous one: what that one encrypted can no longer be read. */
    fun create(): VaultCipher
}

/**
 * The note, in `device_setting`, that the last launch found no device key, or one that does not
 * open the envelope of the data key: it says only that.
 * Blocking, like its store.
 */
class MissingKeyNote(private val settings: DeviceSettingStore) {

    val isSet: Boolean get() = settings.get(SETTING_KEY) == SET

    fun set() = settings.put(SETTING_KEY, SET)

    /** Writes only when the note is set: the ordinary launch leaves the table alone. */
    fun clear() {
        if (isSet) settings.put(SETTING_KEY, CLEARED)
    }

    companion object {
        const val SETTING_KEY = "vault_key_missing"
        private const val SET = "true"
        private const val CLEARED = "false"
    }
}
