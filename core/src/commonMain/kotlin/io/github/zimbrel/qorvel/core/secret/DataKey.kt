package io.github.zimbrel.qorvel.core.secret

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import kotlin.io.encoding.Base64

/** Draws data keys and encrypts under them, in the process: no call to the device's key store. */
interface DataKeys {

    /** A fresh random key of [KEY_SIZE] bytes. */
    fun draw(): ByteArray

    /** A cipher under [key], of which it keeps its own copy. */
    fun cipher(key: ByteArray): DataCipher

    /** A cipher under a key held by nothing else: the vault's fallback when the Keystore fails. */
    fun sessionKey(): DataCipher = cipher(draw())

    companion object {
        /** AES-256. */
        const val KEY_SIZE = 32
    }
}

/**
 * The data key encrypted under the [DeviceKey], in `device_setting`: in the same database as all that the
 * data key encrypts, so that no loss of the last writes can keep those and lose the envelope.
 * Blocking, like its store.
 */
internal class DataKeyEnvelope(private val settings: DeviceSettingStore) {

    /** Null when no data key was ever kept; a damaged text reads as bytes that no key opens. */
    fun load(): ByteArray? = settings.get(SETTING_KEY)?.let {
        try {
            Base64.decode(it)
        } catch (_: IllegalArgumentException) {
            ByteArray(0)
        }
    }

    fun save(sealed: ByteArray) = settings.put(SETTING_KEY, Base64.encode(sealed))

    companion object {
        const val SETTING_KEY = "vault_data_key"
    }
}

/** The database failed while the vault opened, not the key store: the opening fails, and can be made again. */
internal class StoredRowsException(override val cause: Exception) : Exception(cause)

/**
 * Finds the vault's data key, or makes it: the one key that encrypts `source_secret` and the encrypted
 * columns, drawn at random and kept only in its [DataKeyEnvelope]. The device key is used a fixed
 * number of times per launch, whatever is encrypted afterwards. Blocking.
 */
internal class DataKeyOpener(
    private val deviceKey: DeviceKey,
    private val dataKeys: DataKeys,
    private val rows: SecretRows,
    settings: DeviceSettingStore,
) {
    private val envelope = DataKeyEnvelope(settings)
    private val missingKey = MissingKeyNote(settings)

    /**
     * The cipher under the data key, checked by a round trip; null when this session must stay in memory.
     * Fails when the key store does, which says nothing of the key: the note stays as it is; with a
     * [StoredRowsException] when the database does.
     */
    fun open(): DataCipher? {
        val device = deviceKey.existing()
        val sealed = stored { envelope.load() }
        if (device != null && sealed != null) {
            unwrap(device, sealed)?.let { key ->
                stored { missingKey.clear() }
                return checkedCipher(key)
            }
        }
        val nothingToLose = sealed == null && stored { rows.allSecrets() }.isEmpty()
        if (!nothingToLose && !stored { missingKey.isSet }) {
            stored { missingKey.set() }
            return null
        }
        return renew(device)
    }

    /**
     * Keeps a new data key under [device], or under a new device key when there is none. Its envelope is
     * opened through the key store, asked again, then stored, all before the key encrypts anything. A
     * process killed on the way leaves at most an envelope that no longer opens, still noted as missing.
     */
    private fun renew(device: VaultCipher?): DataCipher? {
        val sealer = device ?: deviceKey.create()
        val key = dataKeys.draw()
        val sealed = seal(sealer, key)
        val reread = deviceKey.existing()?.let { unwrap(it, sealed) }
        val same = reread.contentEquals(key)
        reread?.fill(0)
        if (!same) {
            key.fill(0)
            return null
        }
        val cipher = checkedCipher(key) ?: return null
        stored {
            envelope.save(sealed)
            missingKey.clear()
        }
        return cipher
    }

    private fun seal(device: VaultCipher, key: ByteArray): ByteArray {
        val plain = HEADER + key
        return device.seal(plain).also { plain.fill(0) }
    }

    /** The key inside [sealed], or null when [device] does not open it or finds something else in it. */
    private fun unwrap(device: VaultCipher, sealed: ByteArray): ByteArray? {
        val plain = try {
            device.open(sealed)
        } catch (_: UnreadableCipherTextException) {
            return null
        }
        val isKey = plain.size == HEADER.size + DataKeys.KEY_SIZE && HEADER.indices.all { plain[it] == HEADER[it] }
        return if (isKey) plain.copyOfRange(HEADER.size, plain.size).also { plain.fill(0) } else null
    }

    /** The cipher under [key], which is erased; null when a round trip gives something else. */
    private fun checkedCipher(key: ByteArray): DataCipher? {
        val cipher = dataKeys.cipher(key)
        key.fill(0)
        return cipher.takeIf { it.open(it.seal(ROUND_TRIP_PROBE)).contentEquals(ROUND_TRIP_PROBE) }
    }

    /** Reads or writes the database. */
    private inline fun <T> stored(access: () -> T): T = try {
        access()
    } catch (e: Exception) {
        throw StoredRowsException(e)
    }

    private companion object {
        /** Before the key in its envelope: a key store that returns garbage is not trusted with a wrong key. */
        val HEADER = "qorvel-data-key-1".encodeToByteArray()
        val ROUND_TRIP_PROBE = "qorvel-round-trip".encodeToByteArray()
    }
}
