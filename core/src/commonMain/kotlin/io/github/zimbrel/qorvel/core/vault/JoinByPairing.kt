package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.JoinedVault
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.PairingDevice
import io.github.zimbrel.qorvel.core.crypto.PairingGuest
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SealedKeyring
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.sync.PendingRemovals
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** What a device that another one lets in asks of a storage with device tokens (`pairing-v1.md` § 6 and § 7). What fails throws, and names neither a token nor a mailbox. */
interface PairedStorage {
    /** Shows [enrolmentToken] until the device that opened [mailbox] has approved it, and returns the token of this device: the storage gives it once. */
    suspend fun enrol(mailbox: String, enrolmentToken: ByteArray): String

    /** The version [version] of the keyring of [vault], the one in force when it is null; null when there is none. */
    suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion?
}

/** This device as it presents itself in one attempt, and what the storage gave it since. */
internal class PresentedDevice(val device: PairingDevice, val id: String) {
    var token: String? = null

    override fun toString(): String = "PresentedDevice(hidden)"
}

/**
 * The end of a pairing on the side of the new device (`pairing-v1.md` § 7). It [present]s itself, the messages of [PairingGuest] go to and fro, then it
 * [join]s the vault that they led to.
 *
 * The identifier and the keys of an attempt serve for that one alone: a vault may have taken them in though this device never heard of it, and takes no
 * device twice. The identifiers are kept with those of the joinings with the 24 words ([JoinTries]), and lose their place once this device has its own.
 */
class JoinByPairing(database: QorvelDatabase, private val household: HouseholdVault, clock: Clock, private val ioContext: CoroutineContext) {
    private val tries = JoinTries(database, clock, ioContext)
    private val removals = PendingRemovals(database, clock, ioContext)

    /** For one attempt. Null when this device has a vault already, or when it does not keep its keys. */
    internal suspend fun present(description: DeviceDescription): PresentedDevice? {
        withContext(ioContext) { Libsodium.load() }
        if (household.state() != VaultState.NONE) return null
        val own = household.deviceId.takeUnless { household.nameOf(it) in tries.all() }
        val id = own ?: newRecordId()
        tries.add(household.nameOf(id))
        return household.present(id, description, isAnew = own == null)?.let { PresentedDevice(it, id) }
    }

    /**
     * Makes this device, [presented] in [mailbox], one of the vault [joined], as soon as the other device let it in. Nothing is written before the keyring of the
     * storage proved to be the one that this other device signed. It throws what the storage throws, and can then be called again: the token is not asked twice.
     */
    internal suspend fun join(presented: PresentedDevice, joined: JoinedVault, mailbox: Identifier, storage: PairedStorage): JoinOutcome {
        val token = presented.token ?: enrol(joined, mailbox, storage).also { presented.token = it }
        val outcome = household.join(presented.id, alongside = { leaveFormerTries(presented) }) { reader, keyrings ->
            try {
                readKeyrings(presented.device, joined, reader, keyrings) { version -> storage.keyring("${joined.vault}", token, version) }
            } catch (_: RefusedBytesException) {
                false
            }
        }
        return when (outcome) {
            RestoreOutcome.RESTORED -> JoinOutcome.Done(token)
            null -> JoinOutcome.NotTheVault
            else -> JoinOutcome.Refused(outcome)
        }
    }

    private fun leaveFormerTries(presented: PresentedDevice) {
        removals.note(tries.others(presented.device.keys.identifier))
        tries.forget()
    }

    private suspend fun enrol(joined: JoinedVault, mailbox: Identifier, storage: PairedStorage): String {
        val shown = joined.enrolmentToken.read { it.copyOf() }
        try {
            return storage.enrol("$mailbox", shown)
        } finally {
            shown.fill(0)
        }
    }

    /**
     * Adds to [keyrings] the last one that the host signed, then each that follows, up to the one in force. Another device may have changed the vault since: those
     * it signed are passed over on the way down, as long as this device has its place there. False when the storage has not all of them.
     */
    private suspend fun readKeyrings(
        self: PairingDevice,
        joined: JoinedVault,
        reader: KeyringReader,
        keyrings: MutableList<Keyring>,
        ask: suspend (version: Long?) -> KeyringVersion?,
    ): Boolean {
        val inForce = ask(null) ?: return false
        suspend fun at(version: Long): ByteArray? = (if (version == inForce.version) inForce else ask(version))?.bytes
        var version = inForce.version
        while (keyrings.isEmpty()) {
            val bytes = at(version) ?: return false
            // Any other version would lead round and round.
            if (SealedKeyring(bytes).version != version) return false
            try {
                keyrings += Keyring.openFromHost(bytes, joined.vault, joined.host, self.keys, reader)
            } catch (e: RefusedBytesException) {
                if (e.check != RefusedBytesException.Check.AUTHOR) throw e
                version--
            }
        }
        while (version < inForce.version) {
            version++
            keyrings += keyrings.last().openNext(at(version) ?: return false, reader) ?: return false
        }
        return true
    }
}
