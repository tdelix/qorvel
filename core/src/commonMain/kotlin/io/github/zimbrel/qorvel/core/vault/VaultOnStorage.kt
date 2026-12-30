package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.isStorageOrigin
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.publicKeys
import io.github.zimbrel.qorvel.core.crypto.sha256
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.seconds

/** A storage that takes a vault it does not have yet (`spec/api/sync-v1.yaml`). What fails throws, and names neither a code nor a token. */
interface CreationStorage {
    /**
     * Has the storage keep [vault], whose keyring in force is [keyring], and find it by the token of hash [recoveryTokenHash]. [code] is what whoever runs the
     * storage gives to those who may put a vault on it. [device] is the one that asks.
     */
    suspend fun createVault(code: String, vault: String, device: String, recoveryTokenHash: ByteArray, keyring: ByteArray): VaultCreation
}

/** What a storage said of a vault to keep. */
sealed interface VaultCreation {
    /** [deviceToken] is given this once. */
    class Created(val deviceToken: String) : VaultCreation {
        override fun toString(): String = "Created(hidden)"
    }

    data object CodeRefused : VaultCreation

    /** Something answered, that is not a storage: another site, or what stands in front of the storage and lets nobody in from here. */
    data object NotAStorage : VaultCreation

    /** It has this vault, or one that these words find: it does not tell which. */
    data object Exists : VaultCreation
}

/** The devices of [vault] as they were read to be shown: [own] is this one, and [others] those that can lose their place. [keyring] tells which keyring that was, and [members] who let each one in, those that are out included. */
data class SeenDevices(val vault: String, val keyring: String, val own: VaultDevice, val others: List<VaultDevice>, val members: List<VaultMember> = emptyList())

/** What became of a vault to put on a storage. But for [Done], nothing changed on this device. */
sealed interface PutOutcome {
    data object Done : PutOutcome

    data class WrongWords(val fault: WordsFault) : PutOutcome

    /** They are 24 words that go together, but not those of the vault. */
    data object OtherWords : PutOutcome
    data object UnusableOrigin : PutOutcome

    /** There is no vault that this device opens. */
    data object NoVault : PutOutcome

    /** Others than this device have their place in the vault: the user is to be shown them first. Nothing was sent. */
    data class DevicesToSee(val seen: SeenDevices) : PutOutcome

    /** This device exchanges through a storage already. */
    data object HasStorage : PutOutcome
    data object CodeRefused : PutOutcome

    /** What answers at this address, from here, is not a storage. */
    data object NotAStorage : PutOutcome

    /**
     * The storage has a vault for these words: that of another device, or this very one, when the answer to a former try was lost. The way in is that of a new
     * device, in the place of the vault there is ([JoinByWords.read]).
     */
    data object Exists : PutOutcome

    /** The storage may have taken it: the next try tells. */
    data object NoAnswer : PutOutcome
}

/**
 * Puts the vault of this device on a storage, for the others to join it there. The 24 words are asked for again, but for whoever has just written them down
 * ([FreshKeys]): they give the token by which the storage finds the vault for whoever has them, and the device keeps neither. The storage gets the hash of that token and the sealed keyring: no word, nor any key.
 *
 * The storage has no keyring but the one it is given, and the words open a vault from none but one that they signed. When a device signed the one in force, or
 * when the vault comes from another storage, the words sign the next one, with the same devices and a new key: the new key also has this device tell the
 * storage, in a snapshot, all that the former one had. What the words sign is believed everywhere, and
 * a device that was lost would keep its place by it: nothing leaves before the user was shown the others that have one ([PutOutcome.DevicesToSee]).
 */
class VaultOnStorage(private val household: HouseholdVault, private val ioContext: CoroutineContext) {

    /**
     * [words] as typed; [origin] as `format-v1.md` § 2 writes it ([storageOriginOf]). Once asked for it goes on to its end, whatever becomes of the caller.
     *
     * [seen] is what [PutOutcome.DevicesToSee] gave, once the user looked at it, and [without] those of its [SeenDevices.others] that lose their place.
     */
    suspend fun put(storage: CreationStorage, origin: String, code: String, words: String, seen: SeenDevices? = null, without: Set<String> = emptySet()): PutOutcome {
        require(without.all { id -> seen?.others.orEmpty().any { it.id == id } }) { "not a device that was shown" }
        withContext(ioContext) { Libsodium.load() }
        if (!isStorageOrigin(origin)) return PutOutcome.UnusableOrigin
        val typed = RecoveryCode.read(words)
        if (typed !is RecoveryCode.Reading.Valid) return PutOutcome.WrongWords(checkNotNull(typed.fault()))
        return typed.entropy.use(RecoveryKeys::of).use { keys -> put(storage, origin, code, keys, seen, without) }
    }

    /**
     * The same with the [keys] of the vault that was just made. Once they are closed, or when the vault is not theirs any more, it is [PutOutcome.OtherWords]: the words are
     * to be typed. What was asked for goes on to its end, whatever becomes of [keys].
     */
    suspend fun put(storage: CreationStorage, origin: String, code: String, keys: FreshKeys): PutOutcome {
        require(keys is MadeKeys) { "not keys of a vault" }
        withContext(ioContext) { Libsodium.load() }
        if (!isStorageOrigin(origin)) return PutOutcome.UnusableOrigin
        return keys.copy()?.use { own -> put(storage, origin, code, own, seen = null, without = emptySet()) } ?: PutOutcome.OtherWords
    }

    private suspend fun put(storage: CreationStorage, origin: String, code: String, keys: RecoveryKeys, seen: SeenDevices?, without: Set<String>): PutOutcome =
        untilDone(ioContext) { household.writing { vault -> putWith(storage, StorageOrigin(origin), code, keys, vault, seen, without) } ?: PutOutcome.NoVault }

    private suspend fun putWith(
        storage: CreationStorage,
        origin: StorageOrigin,
        code: String,
        keys: RecoveryKeys,
        vault: OpenedVault,
        seen: SeenDevices?,
        without: Set<String>,
    ): PutOutcome {
        val former = household.storage()
        if (former?.isRefused == false) return PutOutcome.HasStorage
        val held = vault.keyring
        if (!keys.publicKeys().sameAs(held.body.recovery)) return PutOutcome.OtherWords
        val now = held.seenBy(vault.author)
        // Another keyring than the one that was shown may have let in somebody else.
        if (now.others.isNotEmpty() && now != seen) return PutOutcome.DevicesToSee(now)
        val leaving = held.body.devices.filter { it.isActive && "${it.identifier}" in without }.mapTo(HashSet()) { it.identifier }
        if (former == null && leaving.isEmpty() && held.body.signer == Identifier.RECOVERY) return create(storage, origin, code, keys, vault, held.bytes) { true }
        val sealed = keys.signingPair().use { held.next(KeyringSigner(Identifier.RECOVERY, it.privateKey), household.devicesOf(held, leaving), isKeyDoubtful = true) }
        // Read as any device will.
        return held.openNext(sealed, KeyringReader(vault.author, vault.pairs.sealing.privateKey))!!.use { next ->
            create(storage, origin, code, keys, vault, sealed) { with(household) { next.keepAfter(held.hash) } }
        }
    }

    private fun Keyring.seenBy(own: Identifier): SeenDevices {
        val (self, others) = body.devices.filter { it.isActive }.partition { it.identifier == own }
        return SeenDevices("$vault", hash.toHexString(), body.shown(self.single()), others.map(body::shown), body.members(own))
    }

    /** Has [storage] take [keyring], which [keep] puts in force here with the token that it gives: neither is there without the other. */
    private suspend fun create(
        storage: CreationStorage,
        origin: StorageOrigin,
        code: String,
        keys: RecoveryKeys,
        vault: OpenedVault,
        keyring: ByteArray,
        keep: () -> Boolean,
    ): PutOutcome {
        val tokenHash = keys.storeToken(origin).use { token -> token.read { sha256(it) } }
        val creation = try {
            withTimeout(ANSWER_TIMEOUT) { storage.createVault(code, "${vault.keyring.vault}", household.deviceName, tokenHash, keyring) }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return PutOutcome.NoAnswer
        }
        return when (creation) {
            VaultCreation.CodeRefused -> PutOutcome.CodeRefused
            VaultCreation.NotAStorage -> PutOutcome.NotAStorage
            VaultCreation.Exists -> PutOutcome.Exists
            is VaultCreation.Created -> {
                check(household.keepingStorage(KeptStorage(origin.value, creation.deviceToken), household.deviceId) { keep().also { if (it) household.noteBareStorage() } }) { "the vault changed meanwhile" }
                PutOutcome.Done
            }
        }
    }

    private companion object {
        val ANSWER_TIMEOUT = 30.seconds
    }
}

/** The origin that the address [typed] stands for, null when there is none: `https` goes without saying, and what a browser would leave out is left out. */
fun storageOriginOf(typed: String): String? {
    val text = typed.trim().lowercase().trimEnd('/')
    val origin = if ("://" in text) text else "https://$text"
    return listOf(origin, origin.removeSuffix(if (origin.startsWith("https:")) ":443" else ":80")).firstOrNull(::isStorageOrigin)
}
