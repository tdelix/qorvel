package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.crypto.Backup
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.openBackup
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.members
import io.github.zimbrel.qorvel.core.vault.shown
import io.github.zimbrel.qorvel.core.vault.WordsFault
import io.github.zimbrel.qorvel.core.vault.fault
import io.github.zimbrel.qorvel.core.vault.untilDone
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.Source
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext

/** What a backup and the words typed for it give. */
sealed interface RestoreReading {
    /** The caller closes [vault], restored or not. */
    class Found(val vault: RestorableVault) : RestoreReading

    /** Nothing was read of the file. */
    data class WrongWords(val fault: WordsFault) : RestoreReading

    data class Refused(val why: ImportOutcome) : RestoreReading
}

/** An active device of a vault, [id] being what names it there. [addedBy] is what the vault says of who let it in, null when it names nobody that it knows. */
data class VaultDevice(val id: String, val name: String, val platform: String, val addedBy: AddedBy? = null)

/** Who gave a device its place in a vault. */
sealed interface AddedBy {
    data object Words : AddedBy

    /** A device by its [name], which it chose itself: it proves nothing. It may be out since. */
    data class Device(val name: String) : AddedBy
}

/** Where the devices of a vault were read, hence what that list is worth. */
enum class DevicesFrom {
    /** As old as the file: a device that was sold, stolen or taken out since may still be in it. */
    BACKUP,

    /** Up to date. */
    STORAGE,

    /** Of a storage that somebody tampered with: nothing tells which device did. */
    SPOILED_STORAGE,
}

/** Identifiers of devices: those [leaving] the vault unless the user keeps them, and those [unanswered], which the user is to answer for one by one. */
data class ProposedPlaces(val leaving: Set<String>, val unanswered: Set<String> = emptySet())

/**
 * What is proposed of the places of [devices]. Whoever keeps its place gets the new key of the vault, though nothing but what was read says that it is of
 * the household: this is the one place that decides it.
 */
fun proposedPlaces(devices: List<VaultDevice>, from: DevicesFrom): ProposedPlaces {
    val all = devices.mapTo(LinkedHashSet()) { it.id }
    return when (from) {
        DevicesFrom.BACKUP -> ProposedPlaces(leaving = all)
        DevicesFrom.STORAGE -> ProposedPlaces(leaving = emptySet())
        DevicesFrom.SPOILED_STORAGE -> ProposedPlaces(leaving = all, unanswered = all)
    }
}

/** Takes back a vault on a device that has none, from a backup and the 24 words it was made for. */
class VaultRestore(
    private val household: HouseholdVault,
    private val receiver: RecordReceiver,
    private val ioContext: CoroutineContext,
) {
    /** Reads the backup [from] with the 24 [words], as typed. Nothing is written: the devices of the vault are to be shown first. */
    suspend fun read(from: Source, words: String): RestoreReading {
        withContext(ioContext) { Libsodium.load() }
        val typed = RecoveryCode.read(words)
        if (typed !is RecoveryCode.Reading.Valid) return RestoreReading.WrongWords(checkNotNull(typed.fault()))
        return untilDone(ioContext) {
            val keys = typed.entropy.use(RecoveryKeys::of)
            try {
                val backup = openBackup(from, keys, held = null)
                val later = try {
                    household.later(backup.keyring, keys)
                } catch (_: RefusedBytesException) {
                    backup.close()
                    keys.close()
                    return@untilDone RestoreReading.Refused(ImportOutcome.NOT_OPENED)
                }
                RestoreReading.Found(RestorableVault(backup, later, keys, household, receiver))
            } catch (e: Throwable) {
                keys.close()
                if (e is RefusedBytesException) RestoreReading.Refused(e.asOutcome()) else throw e
            }
        }
    }
}

/**
 * A vault read from a backup, with the keys of its words until it is closed. The backup proves that its author was a device of the vault at some time,
 * not that it still is, nor that the others are: whoever restores looks at [devices] first. A device that lost its keys may have taken a [later] keyring
 * than that of the backup: the vault goes on from that one.
 */
class RestorableVault internal constructor(
    private val backup: Backup,
    private val later: Keyring?,
    private val words: RecoveryKeys,
    private val household: HouseholdVault,
    private val receiver: RecordReceiver,
) : AutoCloseable {
    private val using = Mutex()
    private val keyring = later ?: backup.keyring

    @Volatile
    private var isClosed = false

    /** The identifier of the vault. */
    val vault: String = "${keyring.vault}"

    /** Those that have their place in the vault. The words that sign what follows make this list win everywhere. */
    val devices: List<VaultDevice> = keyring.body.devices.filter { it.isActive }.map(keyring.body::shown)

    /** Every device that the vault names, those that are out included, for who let another one in. */
    val members: List<VaultMember> = keyring.body.members(household.nameOf(household.deviceId))

    /**
     * Makes this device, [description], one of the vault, and merges the backup with what it holds: all of it, or nothing. What the backup
     * brings is to be told again: its author may never have sent all of it. The devices whose identifiers are [without] lose their place. The key of the vault changes
     * in any case. With [isInPlace] it takes the place of a vault that this device cannot read any more: the user is to have been told. [by] as in [io.github.zimbrel.qorvel.core.vault.JoinableVault.join]: the PINs of this device count, not those of the backup.
     */
    suspend fun restore(description: DeviceDescription, without: Set<String> = proposedPlaces(devices, DevicesFrom.BACKUP).leaving, isInPlace: Boolean = false, by: List<PinPass> = emptyList()): RestoreOutcome {
        require(devices.map { it.id }.containsAll(without)) { "not a device of this vault" }
        try {
            return using.withLock {
                check(!isClosed) { "closed already" }
                // What the author of the backup had seen of them is in it; nothing else of theirs is taken from then on.
                val leaving = keyring.body.devices.map { it.identifier }.filterTo(HashSet()) { "$it" in without }
                household.restore(keyring, words, description, backup.covered, leaving, isInPlace, by = by) { keep ->
                    receiver.receive(ReceivedRecords.of(backup.state), isToBeTold = true, first = keep, bringsBack = true)
                }
            }
        } catch (_: RefusedBytesException) {
            return RestoreOutcome.DAMAGED
        } finally {
            if (isClosed) wipe()
        }
    }

    override fun close() {
        isClosed = true
        wipe()
    }

    /** Leaves it to [restore] while it runs. */
    private fun wipe() {
        if (using.tryLock()) {
            later?.close()
            backup.close()
            words.close()
            using.unlock()
        }
    }

    override fun toString(): String = "RestorableVault(hidden)"
}
