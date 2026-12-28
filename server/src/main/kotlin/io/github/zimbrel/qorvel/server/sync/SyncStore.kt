package io.github.zimbrel.qorvel.server.sync

import app.cash.sqldelight.TransactionWithReturn
import io.github.zimbrel.qorvel.server.db.ServerDatabase
import java.security.SecureRandom
import java.time.Clock
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** The keyring in force, and the hash of its bytes (what the next one must name). */
class StoredKeyring(val version: Long, val bytes: ByteArray, val hash: ByteArray)

sealed interface CreateResult {
    data object Created : CreateResult

    /** This vault, or this recovery token, exists already: told alike. */
    data object Exists : CreateResult

    /** There are as many vaults as the storage takes. */
    data object TooMany : CreateResult
}

sealed interface ChangeRecoveryResult {
    data object Changed : ChangeRecoveryResult

    /** Another keyring is in force than the one the caller saw. */
    data object KeyringChanged : ChangeRecoveryResult

    /** The new keyring is not framed as a keyring of this vault that follows the one in force. */
    data object Malformed : ChangeRecoveryResult

    /** What the vault keeps would pass its quota. */
    data object QuotaExceeded : ChangeRecoveryResult

    /** The new hash is the one of another vault. */
    data object Refused : ChangeRecoveryResult
}

enum class AddDeviceResult {
    ADDED,

    /** The device has, or had, a token. */
    EXISTS,

    /** Whoever let it in has no right to any more. */
    REFUSED,
}

/** What the sync module keeps, in one SQLite file. Every method that writes several rows does it in one transaction. */
class SyncStore(internal val database: ServerDatabase, internal val clock: Clock = Clock.systemUTC()) {
    internal val now get() = clock.millis()

    /** Drawn each time the server starts. */
    private val run = ByteArray(16).also(SecureRandom()::nextBytes)

    /** The generation of what this run writes in the journal of [vault]: another for each vault, whose cursors then say nothing in another. */
    internal fun generationOf(vault: String): String = sha256(run + vault.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    /**
     * The writers of one process queue here, in turn and for as long as it takes: SQLite alone would have them ask again and again, and fail
     * after a few seconds.
     */
    private val writes = ReentrantLock()

    /** Everything written goes through here: [body] is one transaction, in its turn among [writes]. */
    internal fun <T> writing(body: TransactionWithReturn<T>.() -> T): T = writes.withLock { database.transactionWithResult(bodyWithReturn = body) }

    /** Creates a vault with its first device token and its first keyring, all or nothing. */
    fun createVault(
        vault: String,
        device: String,
        recoveryHash: ByteArray,
        keyring: ByteArray,
        keyringVersion: Long,
        deviceTokenHash: ByteArray,
        maxVaults: Long = Long.MAX_VALUE,
    ): CreateResult = writing {
        if (database.vaultQueries.vaultExists(vault).executeAsOne() > 0 ||
            database.vaultQueries.vaultByRecoveryHash(recoveryHash).executeAsOneOrNull() != null
        ) {
            return@writing CreateResult.Exists
        }
        if (database.vaultQueries.countVaults().executeAsOne() >= maxVaults) return@writing CreateResult.TooMany
        database.vaultQueries.insertVault(vault, recoveryHash, now)
        database.journalGenerationQueries.putGeneration(vault, 0, generationOf(vault))
        database.keyringQueries.insertKeyring(vault, keyringVersion, keyring, sha256(keyring), now, from_words = 1)
        insertDevice(vault, device, deviceTokenHash, enrolledBy = null, isFirst = true)
        CreateResult.Created
    }

    /** The vault of a recovery token hash. */
    fun findVault(recoveryHash: ByteArray): String? =
        database.vaultQueries.vaultByRecoveryHash(recoveryHash).executeAsOneOrNull()

    /** The vault and device of an active device token hash; null when unknown or revoked. */
    fun authenticateDevice(tokenHash: ByteArray): Pair<String, String>? =
        database.deviceQueries.activeDeviceByTokenHash(tokenHash, now).executeAsOneOrNull()?.let { it.vault to it.id }

    fun keyringInForce(vault: String): StoredKeyring? =
        database.keyringQueries.keyringInForce(vault).executeAsOneOrNull()?.let { StoredKeyring(it.version, it.bytes, it.hash) }

    /** The epoch of the keyring in force, null when none can be read. */
    fun epochInForce(vault: String): Long? = keyringInForce(vault)?.let { KeyringHeader.parse(it.bytes)?.epoch }

    /** The last version that came with the recovery token, or the first one: a hint for whoever has the 24 words, which checks it. Null when none is known. */
    fun wordsVersion(vault: String): Long? = database.keyringQueries.lastFromWords(vault).executeAsOneOrNull()

    /** [keyringInForce] with its [wordsVersion], as of one moment: the words may sign the next one meanwhile. */
    fun keyringAndWords(vault: String): Pair<StoredKeyring, Long?>? = database.reading { keyringInForce(vault)?.let { it to wordsVersion(vault) } }

    fun keyringVersion(vault: String, version: Long): ByteArray? =
        database.keyringQueries.keyringVersion(vault, version).executeAsOneOrNull()

    fun keyringCount(vault: String): Long = database.keyringQueries.countKeyrings(vault).executeAsOne()

    fun recoveryHashOf(vault: String): ByteArray? = database.vaultQueries.recoveryHashOf(vault).executeAsOneOrNull()

    /**
     * Puts the next keyring in force and replaces the recovery hash, in one transaction: the vault stays, the old token becomes unknown.
     * [expectedVersion] is the version the caller saw in force; [beforeCommit] runs inside the transaction (a failure there changes nothing).
     */
    fun changeRecovery(
        vault: String,
        expectedVersion: Long,
        keyring: ByteArray,
        newRecoveryHash: ByteArray,
        maxBytes: Long = Long.MAX_VALUE,
        beforeCommit: () -> Unit = {},
    ): ChangeRecoveryResult = writing {
        val current = keyringInForce(vault)
        val header = KeyringHeader.parse(keyring)
        if (current == null || current.version != expectedVersion) return@writing ChangeRecoveryResult.KeyringChanged
        if (header == null || KeyringHeader.parse(current.bytes)?.let { header.follows(it, current.hash) } != true) return@writing ChangeRecoveryResult.Malformed
        if (isFull(vault, keyring.size.toLong(), maxBytes, StorageLimits.WORDS_RESERVE)) return@writing ChangeRecoveryResult.QuotaExceeded
        val owner = database.vaultQueries.vaultByRecoveryHash(newRecoveryHash).executeAsOneOrNull()
        if (owner != null && owner != vault) return@writing ChangeRecoveryResult.Refused
        putInForce(vault, header, keyring, isOfWords = true, isAlone = true)
        database.vaultQueries.replaceRecoveryHash(newRecoveryHash, vault)
        beforeCommit()
        ChangeRecoveryResult.Changed
    }

    /** Reads the database, and throws when it cannot be. */
    fun check() {
        database.vaultQueries.countVaults().executeAsOne()
    }

    /** True when [vault] exists. */
    fun vaultExists(vault: String): Boolean = database.vaultQueries.vaultExists(vault).executeAsOne() > 0

    /**
     * Adds a device with its token hash, for whoever shows the 24 words. [isAllowed] is asked in the transaction: the words may have changed since the caller was let in.
     */
    fun addDevice(vault: String, device: String, tokenHash: ByteArray, isAllowed: () -> Boolean = { true }): AddDeviceResult = writing {
        when {
            !isAllowed() -> AddDeviceResult.REFUSED
            deviceKnown(vault, device) -> AddDeviceResult.EXISTS
            else -> AddDeviceResult.ADDED.also { insertDevice(vault, device, tokenHash, enrolledBy = null) }
        }
    }

    /** The same, for a device that [opener] let in: it is to have its own place still, which a token that waits for a keyring is not. */
    fun enrolDevice(vault: String, opener: String, device: String, tokenHash: ByteArray): AddDeviceResult = writing {
        when {
            !deviceSettled(vault, opener) -> AddDeviceResult.REFUSED
            deviceKnown(vault, device) -> AddDeviceResult.EXISTS
            else -> AddDeviceResult.ADDED.also { insertDevice(vault, device, tokenHash, opener) }
        }
    }

    private fun insertDevice(vault: String, device: String, tokenHash: ByteArray, enrolledBy: String?, isFirst: Boolean = false) {
        val isNamed = device in recipientsInForce(vault)
        val expiresAt = if (isNamed || isFirst) null else now + UNNAMED_MILLIS
        database.deviceQueries.insertDevice(vault, device, tokenHash, now, enrolledBy, if (isNamed) 1 else 0, expiresAt)
    }

    private fun recipientsInForce(vault: String): Set<String> = keyringInForce(vault)?.let { KeyringHeader.parse(it.bytes) }?.recipients.orEmpty()

    /**
     * Has [bytes] be the keyring in force, and the tokens follow it: those of the devices it names are good for good, that of a device named before and not any more is
     * revoked. With [isAlone] so is every token of a device it does not name: whoever knew the former words, or wrote what this one sets aside, may have got one that no
     * list shows. [isOfWords] says that it came with the recovery token. In a transaction.
     */
    internal fun putInForce(vault: String, header: KeyringHeader, bytes: ByteArray, isOfWords: Boolean, isAlone: Boolean) {
        // Nothing sealed under a former key is taken any more.
        if (header.epoch > (epochInForce(vault) ?: 0L)) database.snapshotQueries.forgetFormer(vault)
        database.keyringQueries.insertKeyring(vault, header.version, bytes, sha256(bytes), now, if (isOfWords) 1 else 0)
        val devices = database.deviceQueries
        devices.unrevoked(vault).executeAsList().forEach { device ->
            if (device.id in header.recipients) devices.nameDevice(vault, device.id)
            else if (isAlone || device.named == 1L) devices.revokeDevice(now, vault, device.id)
        }
    }

    /** True when the device has, or had, a token. */
    fun deviceKnown(vault: String, device: String): Boolean = database.deviceQueries.deviceExists(vault, device).executeAsOne() > 0

    /** True while the device has its place, in the keyring in force or as the first of the vault: its token waits for no keyring. */
    fun deviceSettled(vault: String, device: String): Boolean = database.deviceQueries.deviceIsSettled(vault, device).executeAsOne() > 0

    /** True while the device holds an active token. */
    fun deviceActive(vault: String, device: String): Boolean = database.deviceQueries.deviceIsActive(vault, device, now).executeAsOne() > 0

    /**
     * Revokes the token of a device, at once and for good, and those it had given to devices that the keyring in force does not name, or that these had: nobody of the
     * household knows of them. An unknown or revoked device changes nothing.
     */
    fun revokeDevice(vault: String, device: String) = writing<Unit> {
        val named = recipientsInForce(vault)
        val leaving = ArrayDeque(listOf(device))
        while (leaving.isNotEmpty()) {
            val next = leaving.removeFirst()
            database.deviceQueries.revokeDevice(now, vault, next)
            leaving += database.deviceQueries.enrolledBy(vault, next).executeAsList().filter { it !in named }
        }
    }

    /** What the vault keeps, in bytes: entries, attachments, snapshot headers, what is remembered of those that are gone, and every keyring version that is served. */
    fun usageBytes(vault: String): Long = database.reading {
        database.entryQueries.entryBytes(vault).executeAsOne() + database.attachmentQueries.vaultUsage(vault).executeAsOne() +
            database.snapshotQueries.snapshotBytes(vault).executeAsOne() + formerBytes(vault) + database.keyringQueries.keyringBytes(vault).executeAsOne()
    }

    internal fun formerBytes(vault: String): Long = database.snapshotQueries.formerBytes(vault).executeAsOne()

    /** What the storage keeps for itself, by name. */
    fun setting(name: String): ByteArray? = database.settingQueries.settingValue(name).executeAsOneOrNull()

    fun putSetting(name: String, value: ByteArray) = writing<Unit> { database.settingQueries.putSetting(name, value) }

    private companion object {
        /** How long a token is good for a device that no keyring names yet: one that joins with the words has its place once it has read the journal. */
        const val UNNAMED_MILLIS = 24 * 3_600_000L
    }
}
