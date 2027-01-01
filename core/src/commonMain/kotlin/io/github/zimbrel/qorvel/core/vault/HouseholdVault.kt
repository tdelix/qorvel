package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.DevicePairs
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.PairingDevice
import io.github.zimbrel.qorvel.core.crypto.PairingKeys
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SealedKeyring
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.firstKeyring
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.publicKeys
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.overlay.DeviceIdStore
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.UnreadableField
import io.github.zimbrel.qorvel.core.overlay.UnreadableSecrets
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.isVaultGivenBy
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.core.sync.BareStorage
import io.github.zimbrel.qorvel.core.sync.CutOffDevices
import io.github.zimbrel.qorvel.core.sync.FirstReading
import io.github.zimbrel.qorvel.core.sync.HeldChildren
import io.github.zimbrel.qorvel.core.sync.JournalCounters
import io.github.zimbrel.qorvel.core.sync.LaterKeys
import io.github.zimbrel.qorvel.core.sync.Outbox
import io.github.zimbrel.qorvel.core.sync.PendingRemovals
import io.github.zimbrel.qorvel.core.sync.RefusedEntries
import io.github.zimbrel.qorvel.core.sync.plus
import io.github.zimbrel.qorvel.core.sync.seenCountersOf
import io.github.zimbrel.qorvel.core.sync.without
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import io.github.zimbrel.qorvel.core.db.changes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** The vault of the household, as this device finds it. */
enum class VaultState {
    /** There is none, and one can be made. */
    NONE,

    /**
     * The Keystore does not keep the keys of this device: they would go with the process. No vault is made with such keys, and the one there may be
     * is not opened with them.
     */
    KEYS_NOT_KEPT,

    /** There is one, whose keyring this device opens. */
    OPEN,

    /** There is one, but this device lost the keys that open it. Nothing of it is erased. */
    UNREADABLE,
}

/**
 * The vault this device made or joined. It is made on demand alone, never by itself, and nothing is written of it before the user showed that the 24
 * words are kept: until then the database is that of a device without a vault.
 *
 * Its words stand for the forgotten PIN of a profile: as soon as an adult's here has one, whatever brings a vault in or changes its words is refused without that PIN, or that of another adult's, which
 * `by` holds ([isVaultGivenBy]). That is looked at before anything is asked of a storage, then in the transaction that writes.
 *
 * What it keeps in the tables `vault` and `keyring` says nothing without the keys of the device, which the vault of its secrets, [secrets], holds.
 *
 * @param identity this device, author of its records: the very one that dates them.
 */
class HouseholdVault(
    private val database: QorvelDatabase,
    private val secrets: CipherSecretVault,
    private val identity: DeviceIdentity,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
) {
    // The very bytes of the identifier that the clock values carry: one device has one name.
    private val device: Identifier get() = identifierOf(identity.id)
    private val pairStore = DevicePairStore(secrets, ioContext)
    private val unreadableSecrets = UnreadableSecrets(database, secrets, ioContext)
    private val removals = PendingRemovals(database, clock, ioContext)
    private val cutOff = CutOffDevices(database, clock)

    /** What the vault and its storage call this device: 32 lowercase hexadecimal digits. */
    internal val deviceName: String get() = "$device"

    /** The identifier of this device, as the app keeps it. */
    internal val deviceId: String get() = identity.id

    /** What the vault and its storage call the device [id]. */
    internal fun nameOf(id: String): Identifier = identifierOf(id)
    private val making = Mutex()

    suspend fun state(): VaultState {
        val exists = withContext(ioContext) { exists() }
        if (secrets.storage != VaultStorage.ENCRYPTED_ROWS) return VaultState.KEYS_NOT_KEPT
        if (!exists) return VaultState.NONE
        return open()?.use { VaultState.OPEN } ?: VaultState.UNREADABLE
    }

    /**
     * The identifier of this device for as long as there is a vault here, which it opens or not; null without one, and when its keys are not kept. Now, then as it
     * changes: whoever joins may take another one, which the database has before [identity] does.
     */
    fun keptAs(): Flow<String?> =
        database.vaultQueries.selectOne().changes().map { idInDatabase().takeIf { secrets.storage == VaultStorage.ENCRYPTED_ROWS && exists() } }.flowOn(ioContext).distinctUntilChanged()

    private fun idInDatabase(): String = database.deviceSettingQueries.selectByKey(DeviceIdStore.KEY).executeAsOneOrNull()?.value_ ?: identity.id

    /** Where this device exchanges with the others, null when it has no token there: it was given to it once, with its place in the vault. */
    internal suspend fun storage(): KeptStorage? = withContext(ioContext) { if (exists()) pairStore.storageOf(identity.id) else null }

    /**
     * Where this device exchanges with the others, for whoever makes the exchange: null without a vault, and without a token there. The vault is not opened for it,
     * and nothing is read of the keys when there is none.
     */
    suspend fun place(): StoragePlace? = withContext(ioContext) {
        val vault = database.vaultQueries.selectOne().executeAsOneOrNull() ?: return@withContext null
        pairStore.storageOf(identity.id)?.let { StoragePlace(it.origin, "${Identifier(vault.vault_id)}", it.deviceToken) }
    }

    /** What the storage makes of [token], that of this device: see [KeptStorage.isRefused]. */
    internal suspend fun noteTokenRefused(token: String, isRefused: Boolean) = pairStore.noteRefused(token, isRefused)

    /**
     * Whether there is a vault here that this device has no way to exchange with: it does not open it, or has no token that a storage takes, be it that the vault
     * was never put on one. What it holds is safe, and joining a vault again, in the place of this one, tells it to the others.
     */
    internal suspend fun isCutOff(): Boolean = when (state()) {
        VaultState.UNREADABLE -> true
        VaultState.OPEN -> storage().let { it == null || it.isRefused }
        VaultState.NONE, VaultState.KEYS_NOT_KEPT -> false
    }

    /** The key by which the others know what this device signs, null when it keeps none. */
    internal suspend fun signingKey(): ByteArray? = untilDone(ioContext) {
        if (pairStore.areKept()) pairStore.loadOrCreate().use { it.signing.publicKey.copyOf() } else null
    }

    /** That of the last attempt to join a vault, which may not have come to anything. */
    internal suspend fun lastShownKey(): ByteArray? = untilDone(ioContext) { lastShown()?.use { it.signing.publicKey.copyOf() } }

    /** Those that this device showed last: aside, unless it showed the ones it always had. */
    private suspend fun lastShown(): DevicePairs? = pairStore.aside() ?: if (pairStore.areKept()) pairStore.loadOrCreate() else null

    /**
     * Runs [write], which writes the vault down, in a transaction that keeps [storage] for the device [id] too: the vault is never there without it. Nothing is
     * written when it says false.
     */
    internal suspend fun keepingStorage(storage: KeptStorage, id: String, write: () -> Boolean): Boolean = pairStore.keep(storage, id) { row ->
        database.transactionWithResult {
            if (!write()) rollback(false)
            database.sourceQueries.replaceSecret(DevicePairStore.OWNER, row, clock.now().toEpochMilliseconds())
            true
        }
    }

    /** The storage that is about to be kept was just given the vault, by this device: see [BareStorage]. In the transaction that keeps it. */
    internal fun noteBareStorage() = BareStorage(database).begin(clock.now().toEpochMilliseconds())

    /**
     * New words for a vault to be made by [NewVault.confirm], or null unless [state] is [VaultState.NONE]. Nothing is written yet, and closing them leaves
     * no trace. [device] is what the other devices will call this one. Null too without the PIN that is needed among those of [by], which is looked at again as it is made.
     */
    suspend fun prepare(device: DeviceDescription, by: List<PinPass> = emptyList()): NewVault? {
        if (state() != VaultState.NONE) return null
        return withContext(ioContext) {
            if (!isGivenBy(by)) return@withContext null
            Libsodium.load()
            NewVault(SecretBytes(randomBytes(KEY_BYTES)), isFirst = true) { if (make(it, device, by)) WordsCheck.MADE else WordsCheck.REFUSED }
        }
    }

    /** The same, for an app that lets the user copy the words: see [CopyableWords]. */
    suspend fun prepareToCopy(device: DeviceDescription, by: List<PinPass> = emptyList()): CopyableWords? = prepare(device, by)?.let(::NewVaultToCopy)

    /** Whether [passes] let a vault in, by the profiles as they are now. */
    private fun isGivenBy(passes: List<PinPass>): Boolean = database.transactionWithResult { isVaultGivenBy(passes, ProfileStore(database, clock).all()) }

    /** Whether [passes] let another device in the vault: it comes with the adults that it has, whose PIN whoever brings it may know, and one of an adult gives another to each. */
    internal suspend fun isInvitingGivenBy(passes: List<PinPass>): Boolean = withContext(ioContext) { isGivenBy(passes) }

    /** Makes the vault of [entropy]: all of it is written, or nothing. False when there is one already, when the keys of this device are not kept, or without the PIN that is needed. */
    private suspend fun make(entropy: SecretBytes, description: DeviceDescription, by: List<PinPass>): Boolean = making.withLock {
        untilDone(ioContext) {
            if (exists()) return@untilDone false
            pairStore.loadOrCreate().use { pairs ->
                if (!pairs.kept) return@untilDone false
                RecoveryKeys.of(entropy).use { words ->
                    val vaultId = words.newVaultId()
                    val sealed = firstKeyring(vaultId, words, listOf(self(device, description, pairs)))
                    // Read as the next launch will: a keyring this device cannot open is not one to keep.
                    val unreadable = unreadableSecrets.find()
                    reopen(sealed, sha256(sealed), vaultId, pairs).use { it.keepAsFirst(unreadable, by) }
                }
            }
        }
    }

    /** All this device holds waits from then on to be told to the others. */
    private fun Keyring.keepAsFirst(unreadable: List<UnreadableField>, by: List<PinPass>): Boolean {
        val now = clock.now().toEpochMilliseconds()
        return database.transactionWithResult {
            if (exists() || !isGivenBy(by)) return@transactionWithResult false
            keep(listOf(this@keepAsFirst), now, unreadable)
            true
        }
    }

    /**
     * Writes down the vault, whose last keyring is that in force, and that all this device holds waits to be told, but for what was found [unreadable]:
     * whoever still can read it is to be believed. In a transaction.
     */
    private fun keep(keyrings: List<Keyring>, now: Long, unreadable: List<UnreadableField>) {
        val inForce = keyrings.last()
        database.vaultQueries.insert(inForce.vault.toByteArray(), inForce.body.recovery.sealingKey, inForce.body.recovery.signingKey, now)
        keyrings.forEach { it.keepAccepted(now) }
        // Who has a place in it was said as it was written down.
        JoinTries(database, clock, ioContext).dropChosen()
        Outbox(database).noteEverything(now, unreadableSecrets.giveWay(unreadable))
    }

    private fun Keyring.keepAccepted(now: Long) = database.keyringQueries.insert(version, epoch, hash, bytes, now)

    /** This device as its [words] add it to a vault. */
    private fun self(device: Identifier, description: DeviceDescription, pairs: DevicePairs) =
        description.shown().run { KeyringDevice(device, name, platform, pairs.sealing.publicKey, pairs.signing.publicKey, addedBy = Identifier.RECOVERY) }

    /**
     * The last keyring that this device took of the vault of [found], opened with its [words], when it comes after that one; null otherwise. The device may
     * have lost the keys that open it. The caller closes it. [RefusedBytesException] when the words are not those of that keyring: they were changed since.
     */
    internal suspend fun later(found: Keyring, words: RecoveryKeys): Keyring? = withContext(ioContext) {
        val row = database.vaultQueries.selectOne().executeAsOneOrNull()?.takeIf { it.vault_id.contentEquals(found.vault.toByteArray()) }
        val kept = row?.let { database.keyringQueries.selectLatest().executeAsOneOrNull() }?.takeIf { it.version > found.version } ?: return@withContext null
        words.sealingPair().use { Keyring.reopen(kept.sealed_, kept.sha256, found.vault, KeyringReader(Identifier.RECOVERY, it.privateKey)) }
    }

    /**
     * Makes this device, which has no vault, one of that of [found], the last keyring known of it. Its [words] add it, and revoke the devices [without], of
     * whose entries [covered] and what this device holds say which ones were read. The vault gets a new key, whoever keeps its place: nothing says who
     * knows that of [found]. Nothing proves [covered]: of a device that stays, all that it wrote is read again. [counted] are entries of the devices
     * [without] that the storage holds: they count too, though this device has nothing of their content yet. [publish] gets the
     * keyring that does so, before anything is kept, and tells whether the storage took it. [write] is given what writes the vault down, to run in the transaction of all that comes with it; it tells whether it did.
     *
     * [bounds] are those of devices that a keyring held here revoked, and that the storage shows active: what they wrote since stays out, whatever is known of it.
     *
     * With [newId] this device takes that identifier and other keys, as it may have left its own behind in the vault by a former try.
     *
     * [isInPlace] gives up the vault there is, in [VaultState.UNREADABLE] alone or, with [newId], when this device [isCutOff] of it.
     * What the device holds stays, and is told again by the new one it becomes, with another identifier and other keys: the numbers it gave
     * to its entries are never given again. The one it was loses its place.
     *
     * [by]: the PINs that were given, for the one that is needed. Nothing is published without it.
     */
    internal suspend fun restore(
        found: Keyring,
        words: RecoveryKeys,
        description: DeviceDescription,
        covered: Map<Identifier, SeenCounters>,
        without: Set<Identifier>,
        isInPlace: Boolean,
        counted: Map<Identifier, SeenCounters> = emptyMap(),
        bounds: Map<Identifier, SeenCounters> = emptyMap(),
        newId: String? = null,
        by: List<PinPass> = emptyList(),
        publish: suspend (next: ByteArray) -> Boolean = { true },
        write: suspend (keep: () -> Unit) -> Boolean,
    ): RestoreOutcome = making.withLock {
        untilDone(ioContext) {
            val isLost = exists()
            val isToGiveUp = isInPlace && (state() == VaultState.UNREADABLE || newId != null && isCutOff())
            if (isLost && !isToGiveUp) return@untilDone RestoreOutcome.HAS_VAULT
            if (!isGivenBy(by)) return@untilDone RestoreOutcome.PIN_NEEDED
            val id = newId ?: if (isLost) newRecordId() else identity.id
            // It would be taken for the one of before, whose keys are gone.
            if (found.body.devices.any { it.identifier == identifierOf(id) }) return@untilDone RestoreOutcome.KNOWN_DEVICE
            val isAnew = isLost || newId != null
            if (!isAnew) pairStore.dropAside()
            (if (isAnew) pairStore.drawAside() else pairStore.loadOrCreate()).use { pairs ->
                if (!pairs.kept) return@untilDone RestoreOutcome.KEYS_NOT_KEPT
                val former = device
                val seen = if (isLost) heldOf(found.vault) else emptyMap()
                val devices = found.body.devices.map {
                    val isLeaving = it.identifier in without || isLost && it.identifier == former && it.isActive
                    val read = listOfNotNull(covered[it.identifier], seen[it.identifier], counted[it.identifier])
                    if (isLeaving) it.revoked(bounds[it.identifier] ?: read.reduceOrNull(SeenCounters::plus) ?: SeenCounters(0)) else it
                } + self(identifierOf(id), description, pairs)
                val sealed = words.signingPair().use { found.next(KeyringSigner(Identifier.RECOVERY, it.privateKey), devices, isKeyDoubtful = true) }
                // Read as any device will.
                found.openNext(sealed, KeyringReader(identifierOf(id), pairs.sealing.privateKey))!!.use { next ->
                    val now = clock.now().toEpochMilliseconds()
                    // Before anything is kept: a keyring that the storage did not take is not the vault of this device.
                    if (!publish(sealed)) return@untilDone RestoreOutcome.NOT_PUBLISHED
                    val unreadable = unreadableSecrets.find()
                    val isKept = try {
                        write {
                            // Before the profiles of a backup come: those of this device say it.
                            if (!isGivenBy(by)) throw PinNeededException()
                            if (isLost) giveUp()
                            if (id != identity.id) database.deviceSettingQueries.replace(DeviceIdStore.KEY, id, now)
                            keep(listOf(found, next), now, unreadable)
                            JournalCounters(database).cover(readOfTheRevoked(devices, covered + seen))
                        }
                    } catch (_: PinNeededException) {
                        return@untilDone RestoreOutcome.PIN_NEEDED
                    }
                    if (isKept) identity.id = id
                    // Stopped before this, the app finds out as it opens the vault which pairs do.
                    if (isKept) pairStore.settle(pairs.signing.publicKey)
                    if (isKept && isLost && storage() == null) pairStore.forgetStorage()
                    if (isKept) RestoreOutcome.RESTORED else RestoreOutcome.CLOCK_REFUSED
                }
            }
        }
    }

    /** An adult's got a PIN meanwhile: the transaction that writes the vault is to come to nothing. */
    private class PinNeededException : Exception()

    /** The entries whose content this device has, its own that were sent included, if the vault there is is [vault]. */
    private fun heldOf(vault: Identifier): Map<Identifier, SeenCounters> = database.transactionWithResult {
        val row = database.vaultQueries.selectOne().executeAsOne()
        if (!row.vault_id.contentEquals(vault.toByteArray())) return@transactionWithResult emptyMap()
        val counters = JournalCounters(database)
        val unsent = database.outboxQueries.selectSealed(Long.MAX_VALUE) { _, counter, _, _ -> counter!! }.executeAsList().toSet()
        counters.held() + (device to seenCountersOf((1..row.last_counter).filter { it !in unsent }))
    }

    /** Forgets the vault there is, but for what the device holds. In a transaction. */
    private fun giveUp() {
        database.vaultQueries.deleteAll()
        database.keyringQueries.deleteAll()
        database.outboxQueries.deleteSealed()
        database.syncCursorQueries.deleteAll()
        LaterKeys(database).forgetAll()
        RefusedEntries.forgetAll(database)
        FirstReading.forgetAll(database)
        HeldChildren(database).giveUp()
        BareStorage(database).end()
        database.snapshotReadQueries.deleteAll()
        database.entrySeenQueries.deleteAll()
        database.countersCoveredQueries.deleteAll()
        database.deviceSettingQueries.deleteByKey(PendingRemovals.KEY)
    }

    /**
     * New words for the vault, to take the place of the [current] ones, as typed, once [NewVault.confirm] is told that they are kept. Without the current
     * ones there is no way to it, whatever this device holds. Nothing is written yet, and closing them leaves the code as it is.
     *
     * The words sign for the devices of the vault, which win everywhere then: the user looks at them first ([NewCode]). The [storage] of the vault takes the new code
     * before this device does, for it is the one that finds the vault from the words: whatever stops the app between the two, the next exchange takes it from
     * there. Null when the vault is on no storage. [by]: the PINs that were given, for the one that is needed.
     */
    suspend fun prepareNewCode(current: String, storage: CodeStorage?, by: List<PinPass> = emptyList()): NewCodeReading {
        val isGiven = withContext(ioContext) {
            Libsodium.load()
            isGivenBy(by)
        }
        if (!isGiven) return NewCodeReading.PinNeeded
        val typed = RecoveryCode.read(current)
        if (typed !is RecoveryCode.Reading.Valid) return NewCodeReading.WrongWords(checkNotNull(typed.fault()))
        return typed.entropy.use { entropy ->
            val vault = open() ?: return NewCodeReading.NoVault
            vault.use {
                untilDone(ioContext) {
                    if (!RecoveryKeys.of(entropy).use { it.publicKeys() }.sameAs(vault.keyring.body.recovery)) return@untilDone NewCodeReading.OtherWords
                    val devices = vault.keyring.body.devices.filter { it.isActive && it.identifier != vault.author }.map(vault.keyring.body::shown)
                    val leaving = removals.leaving(vault).mapTo(LinkedHashSet()) { "$it" }
                    val cameBy = vault.keyring.body.members(vault.author).filterNot { it.isThisOne }.letInBy(removals.wanted().mapTo(HashSet()) { "$it" }).mapTo(LinkedHashSet()) { it.id }
                    val words = RecoveryKeys.of(entropy)
                    val known = vault.keyring.hash
                    NewCodeReading.Ready(
                        NewCode(devices, leaving, cameBy, words) { without ->
                            val change = CodeChange(known, words, storage, without.mapTo(HashSet()) { checkNotNull(Identifier.parse(it)) }, by)
                            NewVault(SecretBytes(randomBytes(KEY_BYTES)), with = words) { changeCode(change, it) }
                        },
                    )
                }
            }
        }
    }

    /**
     * A change of the words [former], in force with the keyring of hash [known], by which the devices [leaving] lose their place. [next] is the one that makes it, the
     * same at each try: the storage may have it.
     */
    private class CodeChange(val known: ByteArray, val former: RecoveryKeys, val storage: CodeStorage?, val leaving: Set<Identifier>, val by: List<PinPass>) {
        var next: ByteArray? = null
    }

    /**
     * Gives the vault the words of [entropy] and a new key, signed by the former ones and by themselves. Refused when the keyring in force is not the one
     * known any more: whatever changed it, the user is to see it first.
     *
     * Those that are to leave are refused by the storage before anything is signed, and lose their place by this device whatever becomes of the words then.
     */
    private suspend fun changeCode(change: CodeChange, entropy: SecretBytes): WordsCheck = making.withLock {
        untilDone(ioContext) {
            val vault = open() ?: return@untilDone WordsCheck.REFUSED
            vault.use {
                val held = vault.keyring
                // It came back from the storage since.
                if (change.next?.contentEquals(held.bytes) == true) return@untilDone WordsCheck.MADE
                // Now, and not as it is written: once the storage has taken it, the next exchange would bring it here.
                if (!isGivenBy(change.by)) return@untilDone WordsCheck.REFUSED
                if (!held.hash.contentEquals(change.known)) return@untilDone RecoveryKeys.of(entropy).use { whyNotMade(change, it, held) }
                RecoveryKeys.of(entropy).use { words ->
                    if (change.next == null && change.leaving.isNotEmpty() && change.storage != null) {
                        removals.add(change.leaving)
                        // Whatever it answers, the exchange has them refused.
                        val names = change.leaving.mapTo(LinkedHashSet()) { "$it" }
                        cutOff.doubt("${held.vault}", names)
                        val staying = held.body.devices.filter { it.isActive }.mapTo(HashSet()) { it.identifier } - change.leaving
                        change.storage.keepOnly(held, staying, change.former)?.let { return@untilDone it }
                        cutOff.note("${held.vault}", names)
                    }
                    val sealed = change.next ?: change.former.signingPair()
                        .use { held.next(KeyringSigner(Identifier.RECOVERY, it.privateKey), devicesOf(held, change.leaving), newWords = words) }.also { change.next = it }
                    // Read as any device will.
                    held.openNext(sealed, KeyringReader(device, vault.pairs.sealing.privateKey))!!.use { next ->
                        when (change.storage?.change(held.vault, held.version, sealed, change.former, words)) {
                            CodeOnStorage.UNKNOWN -> WordsCheck.UNANSWERED
                            CodeOnStorage.REFUSED -> WordsCheck.REFUSED
                            CodeOnStorage.FORMER_STAY -> WordsCheck.FORMER_STAY
                            CodeOnStorage.TAKEN, null -> if (next.keepAfter(change.known)) {
                                removals.remove(change.leaving)
                                WordsCheck.MADE
                            } else {
                                WordsCheck.REFUSED
                            }
                        }
                    }
                }
            }
        }
    }

    /** What became of [change], by which the vault was to have [words], once [held] came in the place of the keyring that it was to follow: it may have been made before that one. */
    private fun whyNotMade(change: CodeChange, words: RecoveryKeys, held: Keyring) = when {
        held.body.recovery.sameAs(words.publicKeys()) -> WordsCheck.MADE
        held.body.recovery.sameAs(change.former.publicKeys()) -> WordsCheck.FORMER_STAY
        else -> WordsCheck.REFUSED
    }

    /** Puts this keyring in force after that of hash [former]; false, and nothing written, when another one is. */
    internal fun Keyring.keepAfter(former: ByteArray): Boolean = database.transactionWithResult {
        if (!database.keyringQueries.selectLatest().executeAsOne().sha256.contentEquals(former)) return@transactionWithResult false
        keepAccepted(clock.now().toEpochMilliseconds())
        database.vaultQueries.updateRecovery(body.recovery.sealingKey, body.recovery.signingKey)
        true
    }

    /**
     * Takes the keyring [sealed], made elsewhere, as what comes after the one in force. False, and nothing written, when it does not follow from it, or
     * when this device has no place in it any more.
     */
    internal suspend fun follow(sealed: ByteArray): Boolean = making.withLock {
        untilDone(ioContext) {
            val vault = open() ?: return@untilDone false
            vault.use {
                try {
                    // Null for the very one that is held: it was taken meanwhile.
                    vault.keyring.openNext(sealed, KeyringReader(device, vault.pairs.sealing.privateKey))?.use { it.keepAfter(vault.keyring.hash) } ?: true
                } catch (_: RefusedBytesException) {
                    false
                }
            }
        }
    }

    /**
     * Since when the words in force are; null when this device knows of no others, which it does not of those given up before it joined. It takes no key.
     */
    internal suspend fun newWords(): NewWords? = withContext(ioContext) {
        database.transactionWithResult {
            val vault = database.vaultQueries.selectOne().executeAsOneOrNull() ?: return@transactionWithResult null
            val change = database.keyringQueries.selectAll().executeAsList().lastOrNull { SealedKeyring(it.sealed_).isSignedTwice }
            change?.let { NewWords(Identifier(vault.vault_id), it.epoch) }
        }
    }

    /** Every keyring that this device took of [vault] and keeps, with its version, in order: none when it has no vault, or another one. */
    internal suspend fun keyringsOf(vault: Identifier): List<Pair<Long, ByteArray>> = withContext(ioContext) {
        database.transactionWithResult {
            val isIt = database.vaultQueries.selectOne().executeAsOneOrNull()?.vault_id.contentEquals(vault.toByteArray())
            if (isIt) database.keyringQueries.selectAll().executeAsList().map { it.version to it.sealed_ } else emptyList()
        }
    }

    /** The keyring of [version] that this device took, null when it took none. */
    internal suspend fun keyringOf(version: Long): ByteArray? = withContext(ioContext) { database.keyringQueries.selectVersion(version).executeAsOneOrNull()?.sealed_ }

    /**
     * Puts [chain], each one following the other from [common], in the place of what this device took after that one, up to [held]. The journal is read again:
     * what was written there under the keys of [chain] could not be. [move] runs in the same transaction, with the vault as it is from then on. False, and
     * nothing written, when [held] is not in force any more.
     */
    internal suspend fun adopt(held: Keyring, common: Keyring, chain: List<ByteArray>, move: (OpenedVault) -> Unit): Boolean = making.withLock {
        untilDone(ioContext) {
            val vault = open() ?: return@untilDone false
            vault.use {
                if (!vault.keyring.hash.contentEquals(held.hash)) return@untilDone false
                val reader = KeyringReader(device, vault.pairs.sealing.privateKey)
                val opened = mutableListOf<Keyring>()
                try {
                    chain.forEach { opened += checkNotNull((opened.lastOrNull() ?: common).openNext(it, reader)) }
                    val now = clock.now().toEpochMilliseconds()
                    database.transaction {
                        database.keyringQueries.deleteAfter(common.version)
                        opened.forEach { it.keepAccepted(now) }
                        val recovery = opened.last().body.recovery
                        database.vaultQueries.updateRecovery(recovery.sealingKey, recovery.signingKey)
                        database.syncCursorQueries.deleteAll()
                        LaterKeys(database).forgetAll()
                        move(OpenedVault(vault.author, opened.last(), vault.pairs))
                    }
                } finally {
                    opened.forEach { it.close() }
                }
                true
            }
        }
    }

    /** The devices of the vault, those that lost their place included; empty when there is none that this device opens. */
    suspend fun members(): List<VaultMember> = open()?.use { vault ->
        vault.keyring.body.members(vault.author)
    }.orEmpty()

    /** Emits now, then each time the devices of the vault may have changed. */
    internal fun memberChanges(): Flow<Unit> = database.keyringQueries.selectLatest().changes()

    /**
     * The keyring that follows [held] without the devices [leaving], of whose entries those read here are the last to count. Null when [held] is not in
     * force any more. It is not in force yet: [follow] takes it once the storage has it.
     */
    internal suspend fun without(leaving: Set<Identifier>, held: Keyring): ByteArray? = after(held) { devicesOf(held, leaving) }

    /** The devices of [held] once those [leaving] lost their place, of whose entries those read here are the last to count. On the thread of the database. */
    internal fun devicesOf(held: Keyring, leaving: Set<Identifier>): List<KeyringDevice> {
        val seen = database.transactionWithResult { JournalCounters(database).held() }
        return held.body.devices.map { if (it.isActive && it.identifier in leaving) it.revoked(seen[it.identifier] ?: SeenCounters(0)) else it }
    }

    /** The same, with [guest] in it. The key of the vault stays: it is given to the guest, and those of before with it. */
    internal suspend fun including(guest: KeyringDevice, held: Keyring): ByteArray? = after(held) { it + guest }

    private suspend fun after(held: Keyring, change: (List<KeyringDevice>) -> List<KeyringDevice>): ByteArray? = writing { vault ->
        withContext(ioContext) {
            if (!vault.keyring.hash.contentEquals(held.hash)) return@withContext null
            vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), change(vault.keyring.body.devices))
        }
    }

    /**
     * This device under the identifier [id], as it presents itself to one of a vault; null when it has a vault already, or when it does not keep its keys.
     * With [isAnew] it draws other keys: a vault may know those of before. [isInPlace] is for a device that [isCutOff] of its vault, which it opens still
     * until it has its place in the other one.
     */
    internal suspend fun present(id: String, description: DeviceDescription, isAnew: Boolean, isInPlace: Boolean = false): PairingDevice? = making.withLock {
        untilDone(ioContext) {
            if (!hasRoom(isInPlace)) return@untilDone null
            if (!isAnew) pairStore.dropAside()
            (if (isAnew) pairStore.drawAside() else pairStore.loadOrCreate()).use { pairs ->
                if (!pairs.kept) return@untilDone null
                val keys = PairingKeys(identifierOf(id), pairs.sealing.publicKey, pairs.signing.publicKey)
                description.shown().run { PairingDevice(keys, name, platform) }
            }
        }
    }

    /** The keys of [device], drawn by [present] for an attempt that nobody can go on with, are kept no more. Nothing changes when others took their place, or for those in force:
     * a vault that they were left beside takes them first, and when it cannot, nothing is dropped. */
    internal suspend fun forget(device: PairingDevice): Unit = making.withLock {
        untilDone(ioContext) {
            open()?.close()
            pairStore.dropAside(device.keys.signingKey)
        }
    }

    /**
     * Makes this device, which has no vault and was let in under the identifier [id], one of the vault whose keyrings [read] adds, from the one that lets it in to
     * the one in force; false from it, and nothing is written. [storage] is kept, and [alongside] runs with the keyring in force, in the transaction that writes the
     * vault down. Null when there was none to write. [isInPlace] gives up the vault there is, when this device [isCutOff] of it. [by]: the PINs that were given, for the one that is needed.
     */
    internal suspend fun join(
        id: String,
        storage: KeptStorage,
        isInPlace: Boolean,
        by: List<PinPass>,
        alongside: (Keyring) -> Unit,
        read: suspend (KeyringReader, MutableList<Keyring>) -> Boolean,
    ): RestoreOutcome? {
        val pairs = untilDone(ioContext) { lastShown() } ?: return RestoreOutcome.KEYS_NOT_KEPT
        val keyrings = mutableListOf<Keyring>()
        try {
            if (!withContext(ioContext) { read(KeyringReader(identifierOf(id), pairs.sealing.privateKey), keyrings) }) return null
            return making.withLock { untilDone(ioContext) { keepJoined(id, keyrings, storage, isInPlace, by, alongside) } }
        } finally {
            keyrings.forEach { it.close() }
            pairs.close()
        }
    }

    private suspend fun keepJoined(id: String, keyrings: List<Keyring>, storage: KeptStorage, isInPlace: Boolean, by: List<PinPass>, alongside: (Keyring) -> Unit): RestoreOutcome {
        val isLost = exists()
        if (!hasRoom(isInPlace)) return RestoreOutcome.HAS_VAULT
        // Another attempt may have drawn other keys while the storage was asked: this keyring would never open again.
        val shown = lastShownKey()
        val isOurs = shown != null && keyrings.last().body.devices.any { it.identifier == identifierOf(id) && it.signingKey.contentEquals(shown) }
        if (!isOurs) return RestoreOutcome.KNOWN_DEVICE
        val unreadable = unreadableSecrets.find()
        val now = clock.now().toEpochMilliseconds()
        val isKept = keepingStorage(storage, id) {
            if (!isGivenBy(by)) return@keepingStorage false
            if (isLost) giveUp()
            if (id != identity.id) database.deviceSettingQueries.replace(DeviceIdStore.KEY, id, now)
            keep(keyrings, now, unreadable)
            alongside(keyrings.last())
            true
        }
        if (!isKept) return RestoreOutcome.PIN_NEEDED
        identity.id = id
        shown?.let { pairStore.settle(it) }
        return RestoreOutcome.RESTORED
    }

    /** Whether [keyring] is the one in force here still. */
    internal suspend fun holds(keyring: Keyring): Boolean = withContext(ioContext) { database.keyringQueries.selectLatest().executeAsOneOrNull() }?.sha256.contentEquals(keyring.hash)

    /**
     * Runs [write] with the vault, whose words and keys do not change meanwhile: nothing is to be written under those that were just given up. Null, and
     * nothing run, when [open] gives none. Neither this nor a change of the vault is to be called from [write].
     */
    internal suspend fun <T : Any> writing(write: suspend (OpenedVault) -> T?): T? = making.withLock { open()?.use { write(it) } }

    /** The vault with the keys of this device, which the caller closes; null when there is none, or when this device has not the keys to open it. */
    internal suspend fun open(): OpenedVault? = untilDone(ioContext) {
        val row = database.vaultQueries.selectOne().executeAsOneOrNull()
        val kept = database.keyringQueries.selectLatest().executeAsOneOrNull()
        if (row == null || kept == null) return@untilDone null
        fun openedBy(pairs: DevicePairs) = try {
            OpenedVault(device, reopen(kept.sealed_, kept.sha256, Identifier(row.vault_id), pairs), pairs)
        } catch (_: RefusedBytesException) {
            pairs.close()
            null
        }
        // Asked before the pairs are: new ones would be drawn in the place of those missing, and open nothing.
        (if (pairStore.areKept()) openedBy(pairStore.loadOrCreate()) else null)
            // The app was stopped between a vault it joined and the pairs that open it.
            ?: pairStore.aside()?.let { pairs -> openedBy(pairs)?.also { pairStore.settle(pairs.signing.publicKey) } }
    }

    private fun reopen(sealed: ByteArray, hash: ByteArray, vaultId: Identifier, pairs: DevicePairs) =
        Keyring.reopen(sealed, hash, vaultId, KeyringReader(device, pairs.sealing.privateKey))

    private fun identifierOf(id: String) = Identifier(Uuid.parse(id).toByteArray())

    /**
     * Null when this device may join a vault: it has none, or is to give up the one that it [isCutOff] of, and [by] has the PIN that is needed. Why not, otherwise. It waits for the end of whatever makes one
     * meanwhile.
     */
    internal suspend fun whyNotJoin(isInPlace: Boolean, by: List<PinPass>): RestoreOutcome? = making.withLock {
        untilDone(ioContext) { if (!hasRoom(isInPlace)) RestoreOutcome.HAS_VAULT else if (!isGivenBy(by)) RestoreOutcome.PIN_NEEDED else null }
    }

    private suspend fun hasRoom(isInPlace: Boolean) = !exists() || isInPlace && isCutOff()

    private fun exists() = database.vaultQueries.selectOne().executeAsOneOrNull() != null
}

/**
 * Runs [block] to its end and gives its result, even to a caller cancelled meanwhile: what it wrote is not to pass for undone, nor the keys it gives to be
 * lost before anybody can wipe them. A change of dispatcher alone drops the result of a cancelled caller, whatever its job is.
 */
internal suspend fun <T> untilDone(context: CoroutineContext, block: suspend CoroutineScope.() -> T): T = withContext(NonCancellable) { withContext(context, block) }

/** What the words in force, as typed, give when new ones are asked for. */
sealed interface NewCodeReading {
    /** The caller closes [code]. */
    class Ready(val code: NewCode) : NewCodeReading

    data class WrongWords(val fault: WordsFault) : NewCodeReading

    /** They are 24 words that go together, but not those of the vault. */
    data object OtherWords : NewCodeReading

    /** There is no vault, or this device cannot open it. */
    data object NoVault : NewCodeReading

    /** An adult's profile here has a PIN, and neither that one nor that of another adult's was given. */
    data object PinNeeded : NewCodeReading
}

/** What became of a vault to restore. But for [RESTORED], nothing is written of it. */
enum class RestoreOutcome {
    RESTORED,

    /** This device has a vault already: one that it opens, or one that nobody asked to give up. */
    HAS_VAULT,

    /** The vault knows a device of this identifier, with other keys: this one has to take another. */
    KNOWN_DEVICE,

    /** The Keystore does not keep the keys of this device. */
    KEYS_NOT_KEPT,

    /** An adult's profile here has a PIN, and neither that one nor that of another adult's was given. */
    PIN_NEEDED,
    CLOCK_REFUSED,

    /** The storage did not take the keyring that adds this device, or did not answer. */
    NOT_PUBLISHED,

    /** The devices to take out have no access to the storage any more, which then did not take the keyring that adds this one, or did not answer: that is to be done again. */
    OTHERS_OUT,

    /** The storage did not answer when it was asked to refuse the devices to take out: it may do so already. That is to be done again. */
    OTHERS_MAY_BE_OUT,

    /** The storage cannot cut devices off all at once: nobody was, and nothing was signed. */
    STORAGE_TOO_OLD,

    /** What the file holds is not what a device writes. */
    DAMAGED,
}

/** The [vault] on the storage at [origin], which knows this device by its [deviceToken]. */
class StoragePlace(val origin: String, val vault: String, val deviceToken: String) {
    internal fun isSameAs(other: StoragePlace) = origin == other.origin && vault == other.vault && deviceToken == other.deviceToken

    override fun toString(): String = "StoragePlace(hidden)"
}

/** What the other devices of the household see of this one, in their list: its [name], and the [platform] it runs. The storage never reads them. */
data class DeviceDescription(val name: String, val platform: String) {
    /** As every reader takes it, whatever the user or the maker of the device called it. */
    internal fun shown(): DeviceDescription {
        val platform = PairingDevice.shownOf(platform) ?: "unknown"
        return DeviceDescription(PairingDevice.shownOf(name) ?: platform, platform)
    }
}

/**
 * What was [read] of those of [devices] that have no place any more, as far as the keyring counts it. Nobody else reads it for them: a snapshot of theirs
 * could never be replaced otherwise.
 */
internal fun readOfTheRevoked(devices: List<KeyringDevice>, read: Map<Identifier, SeenCounters>): Map<Identifier, SeenCounters> =
    devices.filterNot { it.isActive }.associate { it.identifier to it.seen!! }.let { counted -> counted.without(counted.without(read)) }

/** The words of [vault] were changed at [epoch]: what was sealed to its words before opens with former ones, and with them alone. */
internal class NewWords(val vault: Identifier, val epoch: Long)

/** The vault opened by this device, [author] of what it writes there. */
internal class OpenedVault(val author: Identifier, val keyring: Keyring, val pairs: DevicePairs) : AutoCloseable {
    override fun close() {
        keyring.close()
        pairs.close()
    }

    override fun toString(): String = "OpenedVault(hidden)"
}
