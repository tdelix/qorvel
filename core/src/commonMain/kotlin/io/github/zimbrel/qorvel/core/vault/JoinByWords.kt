package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.backup.proposedPlaces
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SealedKeyring
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.isOfLaterFormat
import io.github.zimbrel.qorvel.core.crypto.publicKeys
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.CutOffDevices
import io.github.zimbrel.qorvel.core.sync.LeavingEntries
import io.github.zimbrel.qorvel.core.sync.PendingRemovals
import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.core.sync.TakenOutHere
import io.github.zimbrel.qorvel.core.sync.TakenOverSnapshot
import io.github.zimbrel.qorvel.core.sync.leavingEntries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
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

    /** A later version of the app wrote what the storage has. */
    data object NewerFormat : JoinReading

    /** The words were changed since, as this device knows and the storage does not: a copy of before was put back there. Nothing is to be signed with these. */
    data object FormerWords : JoinReading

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
 * after version, to the last that holds. Nothing is logged.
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
        val found = when (val search = foundKeyring(access, vaultId, keys)) {
            is KeyringSearch.Stopped -> return search.why
            is KeyringSearch.Found -> search.keyring
        }
        var isHandedOver = false
        try {
            val held = comparedWithHeld(found, access, keys) ?: return JoinReading.FormerWords
            val own = household.nameOf(household.deviceId).takeIf { household.keyringsOf(vaultId).isNotEmpty() }
            val cutOff = CutOffDevices(database, clock)
            val (cut, mayBeCut) = withContext(ioContext) { cutOff.of(vault) to cutOff.doubtful(vault) }
            // What was asked for in the place that this device lost goes with it.
            val wanted = if (own == null) emptySet() else PendingRemovals(database, clock, ioContext).current().mapTo(LinkedHashSet()) { "$it" }
            val takenOut = TakenOutHere(database, clock)
            val outFromHere = withContext(ioContext) { takenOut.of(vault) }
            val chosen = tries.chosen().answeredFor(vault, found.keyring.body.members(own), wanted, outFromHere)
            return JoinReading.Found(JoinableVault(found, held, own, keys, access, origin, id, isInPlace, former, chosen, wanted, takenOut, outFromHere.keys, cutOff, cut, mayBeCut, database, household, tries, clock, ioContext)).also { isHandedOver = true }
        } finally {
            if (!isHandedOver) found.keyring.close()
        }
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
     * The last keyring that holds, read from the last one that the words signed (version 1, or a change of code) up, each checked against the one before. One that is
     * there and does not hold is noise, and so is all that follows it: the token of a device is enough to put it there, and the words sign past it. One that is missing is not:
     * what comes before it is not known to be the last.
     */
    private suspend fun foundKeyring(storage: StorageAccess, vaultId: Identifier, keys: RecoveryKeys): KeyringSearch {
        val inForce = storage.keyring(null) ?: return KeyringSearch.Stopped(JoinReading.NotTheVault)
        suspend fun at(version: Long): ByteArray? = if (version == inForce.version) inForce.bytes else storage.keyring(version)?.bytes
        val hint = inForce.wordsVersion
        var start: Keyring? = null
        var version = hint ?: inForce.version
        while (start == null) {
            if (version !in 1..inForce.version) return KeyringSearch.Stopped(JoinReading.NotTheVault)
            val bytes = at(version) ?: return KeyringSearch.Stopped(JoinReading.NotTheVault)
            if (isOfLaterFormat(bytes)) return KeyringSearch.Stopped(JoinReading.NewerFormat)
            start = orNull { Keyring.openWithWords(bytes, vaultId, keys) }
            // The storage says where the words start from: when that is false, nothing it says is to be believed.
            if (start == null && hint != null) return KeyringSearch.Stopped(JoinReading.NotTheVault)
            if (start == null) version--
        }
        var current: Keyring = start
        val pair = keys.sealingPair()
        val reader = KeyringReader(Identifier.RECOVERY, pair.privateKey)
        var isHandedOver = false
        try {
            val served = hashMapOf(current.version to current.bytes)
            val removers = HashMap<Identifier, Identifier>()
            var noise: ByteArray? = null
            while (current.version < inForce.version && noise == null) {
                val bytes = at(current.version + 1) ?: return KeyringSearch.Stopped(JoinReading.NotTheVault)
                if (isOfLaterFormat(bytes)) return KeyringSearch.Stopped(JoinReading.NewerFormat)
                val next = orNull { current.openNext(bytes, reader) }
                if (next == null) {
                    noise = bytes
                } else {
                    val gone = next.body.devices.filterNot { it.isActive }.map { it.identifier }
                    current.body.devices.filter { it.isActive && it.identifier in gone }.forEach { removers[it.identifier] = next.body.signer }
                    current.close()
                    current = next
                    served[next.version] = next.bytes
                }
            }
            return KeyringSearch.Found(FoundKeyring(current, noise, served, removers)).also { isHandedOver = true }
        } finally {
            pair.close()
            if (!isHandedOver) current.close()
        }
    }

    /**
     * What tells [found] from the keyrings that this device took of the same vault, and holds still; null when the typed words are the former ones, which the storage
     * alone still takes. The bytes are compared first; those that the storage does not have are read with the keys of this device, as the words may have changed since.
     * They are compared with those that were checked on the way, never with what the storage says when it is asked again: it could say anything then.
     */
    private suspend fun comparedWithHeld(found: FoundKeyring, storage: StorageAccess, keys: RecoveryKeys): HeldDifference? {
        val held = household.keyringsOf(found.keyring.vault)
        suspend fun isServed(version: Long, bytes: ByteArray) = found.servedAt(version) { storage.keyring(it)?.bytes }.contentEquals(bytes)
        val (lastVersion, last) = held.lastOrNull() ?: return HeldDifference.NONE
        if (isServed(lastVersion, last)) return HeldDifference.NONE
        val vault = household.open() ?: return HeldDifference(isThere = true, isReadable = false, revoked = emptyMap())
        return vault.use { opened ->
            if (!opened.keyring.body.recovery.sameAs(keys.publicKeys())) {
                val ahead = held.asReversed().takeWhile { (version, bytes) -> !isServed(version, bytes) }
                // The words were changed on the side of this device: those typed are the ones of before, unless they were changed on the other side too.
                if (ahead.any { (_, bytes) -> SealedKeyring(bytes).isSignedTwice }) {
                    val common = held.getOrNull(held.size - ahead.size - 1)?.let { (_, bytes) -> opened.wordsOf(bytes) }
                    if (common == null || common.sameAs(keys.publicKeys())) return null
                }
            }
            HeldDifference(isThere = true, isReadable = true, opened.keyring.body.devices.filterNot { it.isActive }.associate { it.identifier to it.seen!! })
        }
    }

    /** The public keys of the words by [bytes], a keyring that this device took; null when it had no place there yet. */
    private fun OpenedVault.wordsOf(bytes: ByteArray) =
        orNull { Keyring.reopen(bytes, sha256(bytes), keyring.vault, KeyringReader(author, pairs.sealing.privateKey)) }?.use { it.body.recovery }

    private fun <T : Any> orNull(open: () -> T?): T? = try {
        open()
    } catch (_: RefusedBytesException) {
        null
    }
}

private sealed interface KeyringSearch {
    class Found(val keyring: FoundKeyring) : KeyringSearch

    class Stopped(val why: JoinReading) : KeyringSearch
}

/**
 * The last [keyring] of a storage that holds, and [noise], the first after it, that does not; null when it is in force. [served] has the bytes of every version that was read on the way,
 * each vouched for by the next one. [removers] has who signed the one by which each device lost its place on that way: it is not said of those that were out before.
 */
internal class FoundKeyring(val keyring: Keyring, val noise: ByteArray?, private val served: HashMap<Long, ByteArray>, val removers: Map<Identifier, Identifier>) {
    private var isWhole = true

    /** The bytes of [version] that [keyring] follows from, [ask]ed of the storage for those of before, which the next one names by its hash. Null when it gives none, or others. */
    suspend fun servedAt(version: Long, ask: suspend (Long) -> ByteArray?): ByteArray? {
        if (version > keyring.version) return null
        var lowest = served.keys.min()
        while (lowest > version && isWhole) {
            val bytes = ask(lowest - 1)
            isWhole = bytes != null && sha256(bytes).contentEquals(SealedKeyring(served.getValue(lowest)).previousHash)
            if (isWhole) served[--lowest] = bytes!!
        }
        return served[version]
    }
}

/** What this device holds of a vault and that the storage does not show, if it [isThere]. [revoked] are the devices that have no place there, when it [isReadable]. */
internal class HeldDifference(val isThere: Boolean, val isReadable: Boolean, val revoked: Map<Identifier, SeenCounters>) {
    companion object {
        val NONE = HeldDifference(isThere = false, isReadable = true, revoked = emptyMap())
    }
}

/** The [vault] of a storage, for a device that has the token [deviceToken] there and the one of the 24 words, [recoveryToken]. */
internal class StorageAccess(private val storage: RecoveryStorage, private val vault: String, val deviceToken: String, private val recoveryToken: ByteArray) {
    suspend fun keyring(version: Long?): KeyringVersion? = storage.keyring(vault, deviceToken, version)

    suspend fun entries(position: String?) = storage.entries(vault, deviceToken, position, ENTRIES_AT_ONCE)

    suspend fun snapshots() = storage.snapshots(vault, deviceToken)

    suspend fun keepOnly(kept: Set<Identifier>, last: Keyring, noise: ByteArray?): KeptDevices =
        storage.keepOnly(vault, kept.mapTo(HashSet()) { "$it" }, last.version, sha256(last.bytes), noise?.let(::sha256), recoveryToken)

    /** Whether [next] is in force after the version [expected], in the place of the keyring of hash [inForce]. Asked of the storage when its answer is lost, or when a request sent twice may have been refused for itself. */
    suspend fun publish(expected: Long, inForce: ByteArray, next: ByteArray): Boolean {
        var failure: Exception? = null
        try {
            // A request that hangs would hold the vault of this device for as long: it is given the time of a request, not more.
            if (withTimeout(ANSWER_TIMEOUT) { storage.swapKeyring(vault, expected, inForce, next, recoveryToken) }) return true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            failure = e
        }
        val now = try {
            withTimeout(ANSWER_TIMEOUT) { keyring(null) }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val first = failure ?: e
            // What is thrown for want of time would pass for whoever asks being gone.
            throw if (first is CancellationException) StorageException(cause = first) else first
        }
        return now?.bytes.contentEquals(next)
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
    private val search: FoundKeyring,
    private val held: HeldDifference,
    /** What names this device in the vault, when it was one of it. */
    own: Identifier?,
    private val words: RecoveryKeys,
    private val storage: StorageAccess,
    private val origin: StorageOrigin,
    private val id: String,
    private val isInPlace: Boolean,
    former: Map<Identifier, ByteArray?>,
    /** What the user said of its devices, or of those of another vault, by the last try that came to nothing. */
    val formerChoice: PlacesChosen?,
    wanted: Set<String>,
    private val takenOutHere: TakenOutHere,
    outFromHere: Set<String>,
    private val cutOff: CutOffDevices,
    cut: Set<String>,
    mayBeCut: Set<String>,
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val tries: JoinTries,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
) : AutoCloseable {
    private val using = Mutex()

    @Volatile
    private var isClosed = false
    private val found = search.keyring
    private val isOfThisVault = own != null

    /** Whose guests the user is to be asked about once this device has its place. In the transaction that gives it. */
    private var noteTakenOut: () -> Unit = {}
    private val left = former.leftIn(found)

    /** The identifier of the vault. */
    val vault: String = "${found.vault}"

    /** Those that have their place in the vault, but for what this very device left there by a joining that was cut: that goes by itself. */
    val devices: List<VaultDevice> =
        found.body.devices.filter { it.isActive && it.identifier !in left }.map(found.body::shown)

    /** Every device that the vault names, those that are out included, for who let another one in. */
    val members: List<VaultMember> = found.body.members(own)

    /** The storage has keyrings after this one that no device reads: what was changed there last is not known, and a device that was taken out may be in [devices] again. */
    val isEndUnreadable: Boolean = search.noise != null

    /** The storage does not have what this device last knew of the vault: it shows less, or something else. */
    val isUnlikeHeld: Boolean = held.isThere

    /** Those of [devices] that had no place any more in what this device last knew of the vault. */
    val returning: Set<String> = devices.mapNotNullTo(LinkedHashSet()) { device -> device.id.takeIf { id -> held.revoked.keys.any { "$it" == id } } }

    /** Those of [devices] that the storage refuses for good, since this device had it do so or, for the [returning] ones, whoever took them out: with their place or not, they exchange nothing until they are added again. */
    val cut: Set<String> = returning + (cut intersect shown())

    /** Those of [devices] that it may refuse: this device asked for it, and had no answer. */
    val mayBeCut: Set<String> = (mayBeCut intersect shown()) - returning

    /** Which device took this one out, when a device did and the storage shows it. */
    val takenOut: TakenOut? = own?.let { search.removers[it] }?.let { found.body.takenOut(own, it) }?.let { it.copy(suspects = it.suspects intersect shown(), letInBy = it.letInBy.filter(shown()::contains)) }

    /** Those that the user took out in the place that this device lost, whether they are among [devices] still or lost their own meanwhile. */
    val wanted: Set<String> = members.wantedOut(wanted, outFromHere)

    /** Those of [devices] that the user took out before, there or by a former try, which came to nothing: the storage may refuse them already. */
    val chosen: Set<String> = formerChoice?.leavingAmong(vault, shown()).orEmpty() + (this.wanted intersect shown())

    /**
     * Those of [devices] that owe their place, even by way of others, to one that the user took out by a former try, and that were not said to keep it since. Somebody else may have taken
     * that one out meanwhile: it is not in [devices] any more, and those that it let in are.
     */
    val cameBy: Set<String> = formerChoice?.cameByAmong(vault, shown(), members).orEmpty() + ((members.owedTo(this.wanted) intersect shown()) - former()?.confirmed.orEmpty().of(Doubt.GUEST))

    /** What the list of [devices] is worth: nothing vouches for it past a keyring that nobody reads, nor when what this device held of the vault cannot be read. */
    val from: DevicesFrom = if (isEndUnreadable || !held.isReadable) DevicesFrom.SPOILED_STORAGE else DevicesFrom.STORAGE

    /** Those of [devices] that lose their place unless the user says otherwise: one that was said to stay by a former try is not doubted again, but where the list itself is worth nothing. */
    val leaving: Set<String> = proposedPlaces(devices, from).leaving + doubted() + chosen + cameBy

    /**
     * Makes this device, [description], one of the vault. The devices whose identifiers are [without] lose their place, on the storage first: what they wrote
     * until then stays, and nothing else of theirs is taken. The key of the vault changes in any case. Nothing is written here until the storage has taken the
     * keyring that does so. [confirmed] are those that keep it by the answer to a question about them alone, and [along] those of [without] that nothing was said of. It throws what the storage throws.
     *
     * [by] are the PINs that were given: as soon as an adult's profile here has one, that one or that of another adult's is to be among them. Nothing is asked nor noted without it.
     */
    suspend fun join(description: DeviceDescription, without: Set<String> = leaving, confirmed: Confirmed = emptyMap(), along: Set<String> = emptySet(), by: List<PinPass> = emptyList()): JoinOutcome {
        require(devices.map { it.id }.containsAll(without)) { "not a device of this vault" }
        try {
            return using.withLock {
                check(!isClosed) { "closed already" }
                if (household.whyNotJoin(isInPlace, by) == RestoreOutcome.PIN_NEEDED) return@withLock JoinOutcome.Refused(RestoreOutcome.PIN_NEEDED)
                val chosen = formerChoice.then(vault, shown(), without, confirmed, along)
                val about = wanted + chosen.leaving
                tries.note(chosen)
                withContext(ioContext) {
                    cutOff.note(vault, returning - without)
                    // The place that it had is there still, and so is what was said by it.
                    if (isOfThisVault) database.transaction { takenOutHere.note(vault, without, kept = confirmed.of(Doubt.GUEST), about = about) }
                }
                noteTakenOut = {
                    takenOutHere.note(vault, without, kept = confirmed.of(Doubt.GUEST), about = about)
                    takenOutHere.forget(vault, shown() - without)
                }
                joinWith(description, found.body.devices.filter { it.isActive && ("${it.identifier}" in without || it.identifier in left) }.mapTo(HashSet()) { it.identifier }, without.isNotEmpty(), by)
            }
        } finally {
            if (isClosed) wipe()
        }
    }

    /** [areOthersLeaving]: some of [leaving] are devices that the user took out, who is to know that they are cut off whatever comes next. */
    private suspend fun joinWith(description: DeviceDescription, leaving: Set<Identifier>, areOthersLeaving: Boolean, by: List<PinPass>): JoinOutcome {
        // A vault may have come while the user looked at the list: nobody is cut off for a joining that [HouseholdVault.restore] is to refuse, which looks again once it holds the lock.
        household.whyNotJoin(isInPlace, by)?.let { return JoinOutcome.Refused(it) }
        // Whoever put noise there may have let in as many as it takes to put more, were they cut off one by one.
        val staying = found.body.devices.filter { it.isActive }.mapTo(HashSet()) { it.identifier } - leaving
        val names = leaving.mapTo(LinkedHashSet()) { "$it" }
        val added = withContext(ioContext) { cutOff.doubt(vault, names) }
        val answer = try {
            storage.keepOnly(staying + household.nameOf(id), found, search.noise)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (!areOthersLeaving) throw e
            return JoinOutcome.Refused(RestoreOutcome.OTHERS_MAY_BE_OUT)
        }
        // It did nothing of it, unless it is done.
        withContext(ioContext) { if (answer is KeptDevices.Done) cutOff.note(vault, names) else cutOff.forget(vault, added) }
        val inForce = when (answer) {
            is KeptDevices.Done -> answer.inForce
            KeptDevices.Changed -> return JoinOutcome.Refused(RestoreOutcome.NOT_PUBLISHED)
            KeptDevices.StorageTooOld -> return JoinOutcome.Refused(RestoreOutcome.STORAGE_TOO_OLD)
        }
        if (!areOthersLeaving) return joinAfter(description, leaving, inForce, by)
        val outcome = try {
            joinAfter(description, leaving, inForce, by)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            JoinOutcome.Refused(RestoreOutcome.OTHERS_OUT)
        }
        // Another reason is told by the next try, before anything is done.
        return if (outcome is JoinOutcome.Refused) JoinOutcome.Refused(RestoreOutcome.OTHERS_OUT) else outcome
    }

    /** What [joinWith] does once the storage has cut off those that are [leaving], the keyring there being of hash [inForce]. */
    private suspend fun joinAfter(description: DeviceDescription, leaving: Set<Identifier>, inForce: ByteArray, by: List<PinPass>): JoinOutcome {
        val told = if (leaving.isEmpty()) LeavingEntries(emptyMap(), snapshot = null) else leavingEntries(leaving, found, held.revoked.keys, storage::snapshots, storage::entries)
        val outcome = household.restore(
            found,
            words,
            description,
            covered = emptyMap(),
            without = leaving,
            isInPlace = isInPlace,
            counted = told.counters,
            bounds = held.revoked,
            newId = id.takeIf { it != household.deviceId },
            by = by,
            publish = { next ->
                // The storage may take it, and nobody here hear of it.
                tries.add(household.nameOf(id), household.lastShownKey())
                told.snapshot?.let { TakenOverSnapshot(database).keep(it, clock.now().toEpochMilliseconds()) }
                storage.publish(found.version, inForce, next)
            },
            write = { keep ->
                household.keepingStorage(KeptStorage(origin.value, storage.deviceToken), id) {
                    keep()
                    tries.forget()
                    noteTakenOut()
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

    private fun shown() = devices.mapTo(LinkedHashSet()) { it.id }

    /** Those that are back, or that this device was taken out by, for as many reasons as the user did not hear of yet. */
    private fun doubted(): Set<String> {
        val confirmed = former()?.confirmed.orEmpty()
        val (remover, itsGuests) = takenOut?.suspects.orEmpty().partition { it == takenOut?.byId }
        return returning - confirmed.of(Doubt.RETURNING) + (remover - confirmed.of(Doubt.REMOVER)) + (itsGuests - confirmed.of(Doubt.SUSPECT))
    }

    /** [formerChoice], when it is of this very vault. */
    private fun former(): PlacesChosen? = formerChoice?.takeIf { it.vault == vault }

    override fun toString(): String = "JoinableVault(hidden)"
}

/**
 * The identifiers under which this device asked a storage for a place, until it has one. An answer that was lost leaves one of them known to the storage, or in
 * the keyring, though no device has its token or its keys: the next joining takes another one, and gives the place of the former up.
 *
 * Each is kept with the public key by which this device then signed, once it had one to show: a copy of its database bears the same identifiers, and may have
 * a place under one of them, with keys of its own.
 *
 * With them goes what the user said of the devices by the last of these tries, or by the last one to take the vault back: the storage may refuse those that it was to take out already, though they have their place in the vault still.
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

    /** Now, then each time what was said of the devices may have changed. */
    val choices: Flow<Unit> = settings.selectByKey(LEAVING).changes()

    /** Null without a try that came to nothing. */
    suspend fun chosen(): PlacesChosen? = withContext(ioContext) { heldChoice() }

    /** The same, on the thread of the database. */
    fun heldChoice(): PlacesChosen? {
        val (vault, devices) = settings.selectByKey(LEAVING).executeAsOneOrNull()?.value_?.split(' ')?.let { it.first() to it.drop(1) } ?: return null
        fun marked(mark: String) = devices.filter { it.endsWith(mark) }.mapTo(HashSet()) { it.removeSuffix(mark) }
        val (said, along, gone) = listOf(OUT, ALONG, GONE).map(::marked)
        val confirmed = devices.filter { CONFIRMED in it }.associate { text ->
            text.substringBefore(CONFIRMED) to text.substringAfter(CONFIRMED).split(BY).mapNotNullTo(LinkedHashSet()) { name -> Doubt.entries.find { it.name == name } }
        }.filterValues { it.isNotEmpty() }
        return PlacesChosen(vault, devices.mapTo(HashSet()) { it.substringBefore(KEY_MARK) } - gone, said + along + gone, confirmed, along)
    }

    suspend fun note(chosen: PlacesChosen): Unit = withContext(ioContext) { write(chosen) }

    /** The same, on the thread of the database. That nobody was to leave is kept too: it is the last word about those that were to before. */
    fun write(chosen: PlacesChosen) {
        val devices = chosen.shown.map {
            when (it) {
                in chosen.along -> it + ALONG
                in chosen.leaving -> it + OUT
                in chosen.confirmed -> it + CONFIRMED + chosen.confirmed.getValue(it).joinToString(BY) { doubt -> doubt.name }
                else -> it
            }
        } + (chosen.leaving - chosen.shown).map { it + GONE }
        settings.replace(LEAVING, (listOf(chosen.vault) + devices).joinToString(" "), clock.now().toEpochMilliseconds())
    }

    /** On the thread of the database. */
    fun dropChosen() = settings.deleteByKey(LEAVING)

    /** The identifier under which this device has its place in the vault it gives up. */
    suspend fun addSelf(household: HouseholdVault) = add(household.nameOf(household.deviceId), household.signingKey())

    /** In a transaction. */
    fun forget() {
        settings.deleteByKey(KEY)
        dropChosen()
    }

    /** In a transaction. */
    fun held(): Map<Identifier, ByteArray?> = settings.selectByKey(KEY).executeAsOneOrNull()?.value_.orEmpty().split(' ').mapNotNull { text ->
        Identifier.parse(text.substringBefore(KEY_MARK))?.let { it to text.substringAfter(KEY_MARK, "").ifEmpty { null }?.hexToByteArray() }
    }.toMap()

    private companion object {
        const val KEY = "vault_join_tries"
        const val LEAVING = "vault_join_leaving"
        const val KEY_MARK = ':'
        const val OUT = ":out"

        /** Of one that was to leave for the only reason that whoever let it in did. */
        const val ALONG = ":along"

        /** Of one that was to leave, and that the vault had no more by then. */
        const val GONE = ":gone"
        const val CONFIRMED = ":kept="
        const val BY = ","
    }
}

/** Those of these tries that have a place in [keyring], under the key that this device had then. */
internal fun Map<Identifier, ByteArray?>.leftIn(keyring: Keyring): Set<Identifier> =
    keyring.body.devices.filter { it.isActive && this[it.identifier]?.contentEquals(it.signingKey) == true }.mapTo(LinkedHashSet()) { it.identifier }
