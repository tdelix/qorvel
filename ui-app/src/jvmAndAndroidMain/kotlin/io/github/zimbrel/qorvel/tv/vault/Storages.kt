package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.sync.StoppableExchange
import io.github.zimbrel.qorvel.core.vault.CodeReading
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.CreationStorage
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.GuestStorage
import io.github.zimbrel.qorvel.core.vault.HostsInQuestion
import io.github.zimbrel.qorvel.core.vault.JoinByShortCode
import io.github.zimbrel.qorvel.core.vault.JoinByWords
import io.github.zimbrel.qorvel.core.vault.JoinOutcome
import io.github.zimbrel.qorvel.core.vault.JoinReading
import io.github.zimbrel.qorvel.core.vault.JoinableVault
import io.github.zimbrel.qorvel.core.vault.MetDevice
import io.github.zimbrel.qorvel.core.vault.PairingOverException
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RecoveryStorage
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultOnStorage
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_code_over
import io.github.zimbrel.qorvel.resources.vault_code_spoiled
import io.github.zimbrel.qorvel.resources.vault_storage_address_wrong
import io.github.zimbrel.qorvel.resources.vault_storage_former_words
import io.github.zimbrel.qorvel.resources.vault_storage_newer_format
import io.github.zimbrel.qorvel.resources.vault_storage_no_answer
import io.github.zimbrel.qorvel.resources.vault_storage_not_the_vault
import io.github.zimbrel.qorvel.resources.vault_storage_unknown_words
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeout
import org.jetbrains.compose.resources.StringResource

/** The storages of vaults, each at its origin (`https://host`). */
interface Storages {
    /** Puts the vault of this device on the one at [origin]; [seen] and [without] are those of [VaultOnStorage.put]. */
    suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome

    /** The same for the one that was just made, by its [keys]. */
    suspend fun connect(origin: String, code: String, keys: FreshKeys): PutOutcome

    /** The vault that [words] find at [origin]. [isInPlace]: for a device that gives up the one it is cut off from. */
    suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading

    /** The device that shows the short [code], on the storage at [origin]. It waits for its answer as long as it is not cancelled. */
    suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting

    /** Those that let this device in after the user had asked from here that they leave, as long as the user did not [settleHost]. */
    val hosts: Flow<List<VaultMember>>

    /** Whether [host] is to leave the vault still. */
    suspend fun settleHost(host: String, isToLeave: Boolean)
}

/** What a short code led to. */
sealed interface Meeting {
    /** The caller closes [device]. */
    class Met(val device: OtherDevice) : Meeting

    class Refused(val why: StringResource) : Meeting
}

/** A device that says that it is of the vault: [code] is to be compared with what it shows. */
interface OtherDevice : AutoCloseable {
    val code: String

    /** After a yes on this device: waits for the one on the other, and makes this device one of the vault. Null when it is, else why it is not. */
    suspend fun join(): StringResource?

    /** After a no, or when the user leaves. It throws nothing of the storage. */
    suspend fun refuse()
}

/**
 * The [Storages] as this device, [description], reaches them, none of which writes anything of the vault before [exchange] is over ([aside]). [creationAt] and [recoveryAt] give what talks
 * to the one at an origin, which this package does not know how to make, as [guestAt] does for a device that types a short code; they bound the time of each request.
 */
fun deviceStorages(
    exchange: StoppableExchange,
    put: VaultOnStorage,
    join: JoinByWords,
    pairing: JoinByShortCode,
    hosts: HostsInQuestion,
    description: DeviceDescription,
    creationAt: (origin: String) -> CreationStorage,
    recoveryAt: (origin: String) -> RecoveryStorage,
    guestAt: (origin: String) -> GuestStorage,
): Storages = DeviceStorages(put, join, pairing, hosts, description, creationAt, recoveryAt, guestAt).aside(exchange)

private class DeviceStorages(
    private val put: VaultOnStorage,
    private val join: JoinByWords,
    private val pairing: JoinByShortCode,
    private val inQuestion: HostsInQuestion,
    private val description: DeviceDescription,
    private val creationAt: (origin: String) -> CreationStorage,
    private val recoveryAt: (origin: String) -> RecoveryStorage,
    private val guestAt: (origin: String) -> GuestStorage,
) : Storages {
    override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome =
        put.put(creationAt(origin), origin, code, words, seen, without)

    override suspend fun connect(origin: String, code: String, keys: FreshKeys): PutOutcome = put.put(creationAt(origin), origin, code, keys)

    override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading {
        var reading: JoinReading? = null
        try {
            withTimeout(READING_TIMEOUT) { reading = join.read(recoveryAt(origin), origin, words, isInPlace) }
        } catch (_: Exception) {
            // One that came as the time was up would keep its keys.
            (reading as? JoinReading.Found)?.vault?.close()
            currentCoroutineContext().ensureActive()
            return refused(Res.string.vault_storage_no_answer)
        }
        val read = checkNotNull(reading)
        return if (read is JoinReading.Found) FoundReading.Found(Found(read.vault)) else FoundReading.Refused(checkNotNull(read.asRefusal()))
    }

    private fun refused(why: StringResource) = FoundReading.Refused(Opening.Refused(why))

    private inner class Found(private val found: JoinableVault) : FoundVault, AutoCloseable by found {
        override val vault get() = found.vault
        override val devices get() = found.devices
        override val members get() = found.members
        override val from get() = found.from
        override val returning get() = found.returning
        override val cut get() = found.cut
        override val mayBeCut get() = found.mayBeCut
        override val takenOut get() = found.takenOut
        override val formerChoice get() = found.formerChoice
        override val wanted get() = found.wanted
        override val cameBy get() = found.cameBy
        override val isEndUnreadable get() = found.isEndUnreadable
        override val isUnlikeHeld get() = found.isUnlikeHeld

        /** Whether it is in the place of another one was told as it was read. */
        override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean) = when (val outcome = found.join(description, without, confirmed, along)) {
            is JoinOutcome.Done -> RestoreOutcome.RESTORED
            is JoinOutcome.Refused -> outcome.why
            JoinOutcome.NotTheVault -> RestoreOutcome.DAMAGED
        }
    }

    override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting {
        val reading = try {
            pairing.meet(guestAt(origin), origin, code, description, isInPlace)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return Meeting.Refused(Res.string.vault_storage_no_answer)
        }
        return when (reading) {
            is CodeReading.Met -> Meeting.Met(Met(reading.device))
            CodeReading.UnusableOrigin -> Meeting.Refused(Res.string.vault_storage_address_wrong)
            // The letters of the screen give no other.
            CodeReading.WrongCode, CodeReading.Over -> Meeting.Refused(Res.string.vault_code_over)
            CodeReading.Spoiled -> Meeting.Refused(Res.string.vault_code_spoiled)
            is CodeReading.Refused -> Meeting.Refused(checkNotNull(reading.why.asRefusalOfStorage()))
        }
    }

    override val hosts get() = inQuestion.all

    override suspend fun settleHost(host: String, isToLeave: Boolean) = if (isToLeave) inQuestion.remove(host) else inQuestion.keep(host)

    private class Met(private val device: MetDevice) : OtherDevice, AutoCloseable by device {
        override val code get() = device.code

        override suspend fun join(): StringResource? = try {
            when (val outcome = device.join()) {
                is JoinOutcome.Done -> null
                is JoinOutcome.Refused -> outcome.why.asRefusalOfStorage()
                JoinOutcome.NotTheVault -> Res.string.vault_code_spoiled
            }
        } catch (_: PairingOverException) {
            Res.string.vault_code_over
        }

        override suspend fun refuse() = device.refuse()
    }

    private companion object {
        val READING_TIMEOUT = 60.seconds
    }
}

/** Why the words led to no vault on a storage; null when they did. */
fun JoinReading.asRefusal(): Opening? = when (this) {
    is JoinReading.Found -> null
    is JoinReading.WrongWords -> Opening.WrongWords
    JoinReading.UnusableOrigin -> Opening.Refused(Res.string.vault_storage_address_wrong)
    JoinReading.UnknownWords -> Opening.Refused(Res.string.vault_storage_unknown_words)
    JoinReading.NotTheVault -> Opening.Refused(Res.string.vault_storage_not_the_vault)
    JoinReading.NewerFormat -> Opening.Refused(Res.string.vault_storage_newer_format)
    JoinReading.FormerWords -> Opening.Refused(Res.string.vault_storage_former_words, isForOtherWords = true)
    is JoinReading.Refused -> Opening.Refused(checkNotNull(why.asRefusalOfStorage()))
}

/** As [asRefusal], where there is no file. */
fun RestoreOutcome.asRefusalOfStorage() = if (this == RestoreOutcome.DAMAGED) Res.string.vault_storage_not_the_vault else asRefusal()
