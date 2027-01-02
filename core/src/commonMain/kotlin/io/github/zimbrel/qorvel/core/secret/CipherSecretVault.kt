package io.github.zimbrel.qorvel.core.secret

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64

/** Where a [CipherSecretVault] keeps the values given to [SecretVault.put]. */
enum class VaultStorage {
    /** Encrypted under the data key, itself kept under the device key, one row of `source_secret` per source. */
    ENCRYPTED_ROWS,

    /**
     * In memory only: the Keystore failed, or did not give the data key back. Columns are encrypted under a session key
     * and cannot be read after a restart (cache to import again); secrets are asked again.
     */
    MEMORY_ONLY,
}

/**
 * The vault on a [DataCipher]. Keys are `<sourceId>/<field>` ([SecretKey]); the fields of one
 * source are encrypted together, as one JSON object, into the row of that source in [rows]. The
 * decrypted values stay in a cache that serves [get] and [knownValues]. Removing the last field of a
 * source deletes its row. With no [rows] ([VaultStorage.MEMORY_ONLY]) nothing is ever written.
 *
 * A row this vault cannot open (another key, a lost data key) is skipped when the vault opens:
 * its fields read null, and the next [put] for that source replaces it.
 */
class CipherSecretVault private constructor(
    private val cipher: DataCipher,
    private val rows: SecretRows?,
    private val ioContext: CoroutineContext,
    initial: Map<String, String>,
) : SecretVault {

    val storage: VaultStorage = if (rows == null) VaultStorage.MEMORY_ONLY else VaultStorage.ENCRYPTED_ROWS

    private val writeLock = Mutex()

    // Replaced whole on each write, so that knownValues() reads it without a lock.
    @Volatile
    private var values: Map<String, String> = initial

    override suspend fun put(key: String, value: String) {
        val sourceId = SecretKey.sourceIdOf(key)
        writeLock.withLock {
            commit(sourceId, values + (key to value))
        }
    }

    override suspend fun get(key: String): String? {
        SecretKey.sourceIdOf(key)
        return values[key]
    }

    override suspend fun remove(key: String) {
        val sourceId = SecretKey.sourceIdOf(key)
        writeLock.withLock {
            if (key !in values) return
            commit(sourceId, values - key)
        }
    }

    /** Puts all of [changed], of the source [sourceId], in one go; null for what is to go. */
    internal suspend fun change(sourceId: String, changed: Map<String, String?>) {
        require(changed.keys.all { SecretKey.sourceIdOf(it) == sourceId }) { "one source at a time" }
        writeLock.withLock {
            commit(sourceId, values - changed.keys + changed.mapNotNull { (key, value) -> value?.let { key to it } })
        }
    }

    /**
     * Gives each source of [changed] these fields in the place of all it had. [write] is given their rows, null for a source left without any, and writes
     * them itself, in a transaction with whatever goes with them: false when it wrote nothing, and nothing changes here.
     */
    internal suspend fun replacing(changed: Map<String, Map<String, String>>, write: (Map<String, ByteArray?>) -> Boolean): Boolean = writeLock.withLock {
        withContext(ioContext) {
            check(rows != null) { "nothing is kept" }
            val next = values.filterKeys { SecretKey.sourceIdOf(it) !in changed } +
                changed.flatMap { (sourceId, fields) -> fields.map { (field, value) -> SecretKey.of(sourceId, field) to value } }
            write(changed.mapValues { (_, fields) -> if (fields.isEmpty()) null else sealed(fields) }).also { if (it) values = next }
        }
    }

    override suspend fun encrypt(plain: String): ByteArray =
        withContext(ioContext) { cipher.seal(plain.encodeToByteArray()) }

    override suspend fun decrypt(cipher: ByteArray): String =
        withContext(ioContext) { this@CipherSecretVault.cipher.open(cipher).decodeToString() }

    override suspend fun digest(plain: String): String =
        withContext(ioContext) { Base64.encode(cipher.digest(plain.encodeToByteArray()), 0, DIGEST_SIZE) }

    override fun knownValues(): Set<String> = values.values.toSet()

    /**
     * Writes the row of [sourceId] from [next], then caches [next]. Both in one block without suspension:
     * a caller cancelled meanwhile gets its cancellation only after it, so the cache never lags behind the row.
     */
    private suspend fun commit(sourceId: String, next: Map<String, String>) = withContext(ioContext) {
        rows?.store(sourceId, next)
        values = next
    }

    /** Writes the row of [sourceId] from [all], or deletes it when the source has no field left. */
    private fun SecretRows.store(sourceId: String, all: Map<String, String>) {
        val fields = all.filterKeys { SecretKey.sourceIdOf(it) == sourceId }.mapKeys { SecretKey.fieldOf(it.key) }
        if (fields.isEmpty()) {
            deleteSecret(sourceId)
        } else {
            putSecret(sourceId, sealed(fields))
        }
    }

    private fun sealed(fields: Map<String, String>): ByteArray = cipher.seal(JSON.encodeToString(FIELDS, fields).encodeToByteArray())

    companion object {
        /** The bytes kept of a digest: two values never share them by chance, and one is stored with each channel. */
        private const val DIGEST_SIZE = 16

        private val JSON = Json
        private val FIELDS = MapSerializer(String.serializer(), String.serializer())

        /** Opens the vault on [rows], decrypting every row [cipher] can open into the cache. */
        suspend fun open(cipher: DataCipher, rows: SecretRows, ioContext: CoroutineContext): CipherSecretVault {
            val values = withContext(ioContext) {
                buildMap {
                    for ((sourceId, sealed) in rows.allSecrets()) {
                        val fields = try {
                            JSON.decodeFromString(FIELDS, cipher.open(sealed).decodeToString())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            continue
                        }
                        fields.forEach { (field, value) -> put(SecretKey.of(sourceId, field), value) }
                    }
                }
            }
            return CipherSecretVault(cipher, rows, ioContext, values)
        }

        /** A vault that keeps its values in memory only and encrypts columns under [cipher], a session key. */
        fun memoryOnly(cipher: DataCipher, ioContext: CoroutineContext): CipherSecretVault =
            CipherSecretVault(cipher, null, ioContext, emptyMap())
    }
}

/**
 * Opens the app's vault on [rows], under the data key that [deviceKey] protects (envelope encryption);
 * otherwise a [VaultStorage.MEMORY_ONLY] vault under a session key, never a vault in clear. Runs at every
 * launch, the first one included: a key lost between two launches is seen at once.
 *
 * An unstable Keystore may answer once that it has no key, or refuse the envelope of the data key. Once
 * something was encrypted, no key is created again on the first such answer but on the second in a row, at
 * the next launch, remembered by [MissingKeyNote]; this session stays in memory. The old rows are then
 * unreadable for good and the secrets are asked again.
 *
 * A failure of the database goes to the caller, who may open again: memory is the answer to a failing Keystore only.
 */
suspend fun openSecretVault(
    deviceKey: DeviceKey,
    dataKeys: DataKeys,
    rows: SecretRows,
    settings: DeviceSettingStore,
    ioContext: CoroutineContext,
): CipherSecretVault {
    val cipher = withContext(ioContext) {
        try {
            DataKeyOpener(deviceKey, dataKeys, rows, settings).open()
        } catch (e: CancellationException) {
            throw e
        } catch (e: StoredRowsException) {
            throw e.cause
        } catch (_: Exception) {
            null
        }
    }
    return if (cipher != null) {
        CipherSecretVault.open(cipher, rows, ioContext)
    } else {
        CipherSecretVault.memoryOnly(withContext(ioContext) { dataKeys.sessionKey() }, ioContext)
    }
}
