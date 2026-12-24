package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.backup.leavingUnlessKept
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.sync.LeavingEntries
import io.github.zimbrel.qorvel.core.sync.TakenOverSnapshot
import io.github.zimbrel.qorvel.core.sync.leavingEntries
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** What the 24 words and the origin of a storage give. Nothing is signed, nor written of the vault. */
sealed interface JoinReading {
    /** The caller closes [vault], joined or not. */
    class Found(val vault: JoinableVault) : JoinReading

    data class WrongWords(val fault: WordsFault) : JoinReading

    /** What was given is no origin of a storage, or one where the token of the words would cross the network in clear. */
    data object UnusableOrigin : JoinReading

    /** The storage knows no vault of these words. */
    data object UnknownWords : JoinReading

    /** The storage has a vault for them, but its keyrings are not those that these words sign. */
    data object NotTheVault : JoinReading

    /** This device cannot be put in a vault: the reason is that of [RestoreOutcome]. */
    data class Refused(val why: RestoreOutcome) : JoinReading
}

/** How adding this device to the vault ended. But for [Done], nothing is written of it on this device. */
sealed interface JoinOutcome {
    /** The device is of the vault. [deviceToken] is what it shows the storage from now on; [HouseholdVault.storage] has it from then on. */
    class Done(val deviceToken: String) : JoinOutcome {
        override fun toString(): String = "Done(hidden)"
    }

    /** With [RestoreOutcome.NOT_PUBLISHED] the vault changed meanwhile: it is to be read again, with its devices. */
    data class Refused(val why: RestoreOutcome) : JoinOutcome

    /** The storage gives no keyring by which the device that showed itself lets this one in: nothing there is to be believed. */
    data object NotTheVault : JoinOutcome
}

/**
 * Adds this device to the vault of a storage with the 24 words and the origin of the storage, with no other device at hand (`format-v1.md` § 2, § 8 and § 10):
 * [read], then [JoinableVault.join] once the user saw which devices the vault has.
 *
 * The words never leave the device, nor any key derived from them but the token of this one storage, which the storage keeps the hash of and which is
 * shown to no other. The keyrings the storage gives are checked as any device that holds nothing checks them: from the last that the words signed, version
 * after version. Nothing is logged.
 *
 * Each reading asks the storage for a token, under an identifier that it never gave one for: the answer may be lost, and with it a token that the storage
 * does not give twice. The identifiers of the readings that led nowhere are kept, for the vault to be rid of those it may have taken in ([JoinTries]).
 */
class JoinByWords(private val database: QorvelDatabase, private val household: HouseholdVault, private val clock: Clock, private val ioContext: CoroutineContext) {
    private val tries = JoinTries(database, clock, ioContext)

    /**
     * [words] as typed; [origin] as `format-v1.md` writes it. [isInPlace], which the user asks for, is for a device that is cut off from the vault it has
     * ([HouseholdVault.isCutOff]): that one is given up once this device has its place, and all it holds is told to the others.
     */
    suspend fun read(storage: RecoveryStorage, origin: String, words: String, isInPlace: Boolean = false): JoinReading {
        withContext(ioContext) { Libsodium.load() }
        val typed = RecoveryCode.read(words)
        if (typed !is RecoveryCode.Reading.Valid) return JoinReading.WrongWords(checkNotNull(typed.fault()))
        val storageOrigin = runCatching { StorageOrigin(origin) }.getOrNull()
        val keys = typed.entropy.use(RecoveryKeys::of)
        var token: ByteArray? = null
        var isHandedOver = false
        try {
            if (storageOrigin == null) return JoinReading.UnusableOrigin
            token = keys.storeToken(storageOrigin).use { secret -> secret.read { it.copyOf() } }
            return readWith(storage, storageOrigin, token, keys, isInPlace).also { isHandedOver = it is JoinReading.Found }
        } finally {
            if (!isHandedOver) {
                token?.fill(0)
                keys.close()
            }
        }
    }

    private suspend fun readWith(storage: RecoveryStorage, origin: StorageOrigin, token: ByteArray, keys: RecoveryKeys, isInPlace: Boolean): JoinReading {
        when (household.state()) {
            VaultState.NONE -> Unit
            VaultState.KEYS_NOT_KEPT -> return JoinReading.Refused(RestoreOutcome.KEYS_NOT_KEPT)
            else -> if (isInPlace && household.isCutOff()) tries.addSelf(household) else return JoinReading.Refused(RestoreOutcome.HAS_VAULT)
        }
        val vault = storage.findVault(token) ?: return JoinReading.UnknownWords
        val vaultId = Identifier.parse(vault) ?: return JoinReading.NotTheVault
        val former = tries.all()
        val (id, deviceToken) = newDevice(storage, vault, token, former) ?: return JoinReading.Refused(RestoreOutcome.KNOWN_DEVICE)
        val access = StorageAccess(storage, vault, deviceToken, token)
        val found = foundKeyring(access, vaultId, keys) ?: return JoinReading.NotTheVault
        return JoinReading.Found(JoinableVault(found, keys, access, origin, id, isInPlace, former, database, household, tries, clock))
    }

    /** An identifier that the storage gave a token for, with that token; null when it gives none. That of this device, unless it was used already. */
    private suspend fun newDevice(storage: RecoveryStorage, vault: String, token: ByteArray, former: Map<Identifier, ByteArray?>): Pair<String, String>? {
        val own = household.deviceId.takeUnless { household.nameOf(it) in former }
        for (id in listOfNotNull(own, newRecordId())) {
            val name = household.nameOf(id)
            tries.add(name)
            storage.addDevice(vault, "$name", token)?.let { return id to it }
        }
        return null
    }

    /**
     * The keyring in force, read from the last one that the words signed (version 1, or a change of code) up, each checked against the one before.
     * Null when none of them was signed by the words, or when one that follows does not follow.
     */
    private suspend fun foundKeyring(storage: StorageAccess, vaultId: Identifier, keys: RecoveryKeys): Keyring? {
        val inForce = storage.keyring(null) ?: return null
        var start: Keyring? = null
        var version = inForce.version
        while (start == null && version >= 1) {
            val bytes = (if (version == inForce.version) inForce else storage.keyring(version))?.bytes ?: return null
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
                val bytes = storage.keyring(current.version + 1)?.bytes ?: return null.also { current.close() }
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
}

/** The [vault] of a storage, for a device that has the token [deviceToken] there and the one of the 24 words, [recoveryToken]. */
internal class StorageAccess(private val storage: RecoveryStorage, private val vault: String, val deviceToken: String, private val recoveryToken: ByteArray) {
    suspend fun keyring(version: Long?): KeyringVersion? = storage.keyring(vault, deviceToken, version)

    suspend fun entries(position: String?) = storage.entries(vault, deviceToken, position, ENTRIES_AT_ONCE)

    suspend fun drop(device: Identifier) = storage.dropDevice(vault, deviceToken, "$device")

    /** Whether [next] is in force after the version [expected]. Asked of the storage when its answer is lost, or when a request sent twice may have been refused for itself. */
    suspend fun publish(expected: Long, next: ByteArray): Boolean {
        var failure: Exception? = null
        try {
            // A request that hangs would hold the vault of this device for as long: it is given the time of a request, not more.
            if (withTimeout(ANSWER_TIMEOUT) { storage.swapKeyring(vault, expected, next, recoveryToken) }) return true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            failure = e
        }
        val inForce = try {
            withTimeout(ANSWER_TIMEOUT) { keyring(null) }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            throw failure ?: e
        }
        return inForce?.bytes.contentEquals(next)
    }

    fun wipe() = recoveryToken.fill(0)

    private companion object {
        val ANSWER_TIMEOUT = 30.seconds
        const val ENTRIES_AT_ONCE = 500
    }
}

/**
 * The vault that the 24 words found on a storage, with the keys of the words until it is closed. Whoever joins looks at [devices] first: a
 * device that was lost may still be there, and the words that sign what follows make that list win everywhere.
 */
class JoinableVault internal constructor(
    private val found: Keyring,
    private val words: RecoveryKeys,
    private val storage: StorageAccess,
    private val origin: StorageOrigin,
    private val id: String,
    private val isInPlace: Boolean,
    former: Map<Identifier, ByteArray?>,
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val tries: JoinTries,
    private val clock: Clock,
) : AutoCloseable {
    private val using = Mutex()

    @Volatile
    private var isClosed = false
    private val left = former.leftIn(found)

    /** Those that have their place in the vault, but for what this very device left there by a joining that was cut: that goes by itself. */
    val devices: List<VaultDevice> =
        found.body.devices.filter { it.isActive && it.identifier !in left }.map { VaultDevice("${it.identifier}", it.name, it.platform) }

    /**
     * Makes this device, [description], one of the vault. The devices whose identifiers are [without] lose their place, on the storage first: what they wrote
     * until then stays, and nothing else of theirs is taken. The key of the vault changes in any case. Nothing is written here until the storage has taken the
     * keyring that does so. It throws what the storage throws.
     */
    suspend fun join(description: DeviceDescription, without: Set<String> = leavingUnlessKept(devices)): JoinOutcome {
        require(devices.map { it.id }.containsAll(without)) { "not a device of this vault" }
        try {
            return using.withLock {
                check(!isClosed) { "closed already" }
                joinWith(description, found.body.devices.filter { it.isActive && ("${it.identifier}" in without || it.identifier in left) }.mapTo(HashSet()) { it.identifier })
            }
        } finally {
            if (isClosed) wipe()
        }
    }

    private suspend fun joinWith(description: DeviceDescription, leaving: Set<Identifier>): JoinOutcome {
        leaving.forEach { storage.drop(it) }
        val told = if (leaving.isEmpty()) LeavingEntries(emptyMap(), snapshot = null) else leavingEntries(leaving, found, storage::entries)
        val outcome = household.restore(
            found,
            words,
            description,
            covered = emptyMap(),
            without = leaving,
            isInPlace = isInPlace,
            counted = told.counters,
            newId = id.takeIf { it != household.deviceId },
            publish = { next ->
                // The storage may take it, and nobody here hear of it.
                tries.add(household.nameOf(id), household.lastShownKey())
                storage.publish(found.version, next)
            },
            write = { keep ->
                household.keepingStorage(KeptStorage(origin.value, storage.deviceToken), id) {
                    keep()
                    told.snapshot?.let { TakenOverSnapshot(database).keep(it, clock.now().toEpochMilliseconds()) }
                    tries.forget()
                    true
                }
            },
        )
        return if (outcome == RestoreOutcome.RESTORED) JoinOutcome.Done(storage.deviceToken) else JoinOutcome.Refused(outcome)
    }

    override fun close() {
        isClosed = true
        wipe()
    }

    /** Leaves it to [join] while it runs. */
    private fun wipe() {
        if (using.tryLock()) {
            found.close()
            words.close()
            storage.wipe()
            using.unlock()
        }
    }

    override fun toString(): String = "JoinableVault(hidden)"
}

/**
 * The identifiers under which this device asked a storage for a place, until it has one. An answer that was lost leaves one of them known to the storage, or in
 * the keyring, though no device has its token or its keys: the next joining takes another one, and gives the place of the former up.
 *
 * Each is kept with the public key by which this device then signed, once it had one to show: a copy of its database bears the same identifiers, and may have
 * a place under one of them, with keys of its own.
 */
internal class JoinTries(private val database: QorvelDatabase, private val clock: Clock, private val ioContext: CoroutineContext) {
    private val settings = database.deviceSettingQueries

    /** The key of each, null as long as none was shown under that identifier. */
    suspend fun all(): Map<Identifier, ByteArray?> = withContext(ioContext) { held() }

    suspend fun add(device: Identifier, signingKey: ByteArray? = null): Unit = withContext(ioContext) {
        database.transaction {
            val held = held()
            val text = (held + (device to (held[device] ?: signingKey))).entries.joinToString(" ") { (id, key) -> "$id$KEY_MARK${key?.toHexString().orEmpty()}" }
            settings.replace(KEY, text, clock.now().toEpochMilliseconds())
        }
    }

    /** The identifier under which this device has its place in the vault it gives up. */
    suspend fun addSelf(household: HouseholdVault) = add(household.nameOf(household.deviceId), household.signingKey())

    /** In a transaction. */
    fun forget() = settings.deleteByKey(KEY)

    /** In a transaction. */
    fun held(): Map<Identifier, ByteArray?> = settings.selectByKey(KEY).executeAsOneOrNull()?.value_.orEmpty().split(' ').mapNotNull { text ->
        Identifier.parse(text.substringBefore(KEY_MARK))?.let { it to text.substringAfter(KEY_MARK, "").ifEmpty { null }?.hexToByteArray() }
    }.toMap()

    private companion object {
        const val KEY = "vault_join_tries"
        const val KEY_MARK = ':'
    }
}

/** Those of these tries that have a place in [keyring], under the key that this device had then. */
internal fun Map<Identifier, ByteArray?>.leftIn(keyring: Keyring): Set<Identifier> =
    keyring.body.devices.filter { it.isActive && this[it.identifier]?.contentEquals(it.signingKey) == true }.mapTo(LinkedHashSet()) { it.identifier }
