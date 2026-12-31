package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.StoppableExchange
import io.github.zimbrel.qorvel.core.vault.CodeReading
import io.github.zimbrel.qorvel.core.vault.CodeToShow
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.CreationStorage
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.GuestStorage
import io.github.zimbrel.qorvel.core.vault.HostsInQuestion
import io.github.zimbrel.qorvel.core.vault.JoinByShortCode
import io.github.zimbrel.qorvel.core.vault.JoinByShownCode
import io.github.zimbrel.qorvel.core.vault.JoinByWords
import io.github.zimbrel.qorvel.core.vault.JoinOutcome
import io.github.zimbrel.qorvel.core.vault.JoinReading
import io.github.zimbrel.qorvel.core.vault.JoinableVault
import io.github.zimbrel.qorvel.core.vault.MetDevice
import io.github.zimbrel.qorvel.core.vault.OriginReading
import io.github.zimbrel.qorvel.core.vault.PairingOverException
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RecoveryStorage
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.ShownCode
import io.github.zimbrel.qorvel.core.vault.ShownReading
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultOnStorage
import io.github.zimbrel.qorvel.core.vault.WrongQr
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_code_over
import io.github.zimbrel.qorvel.resources.vault_code_spoiled
import io.github.zimbrel.qorvel.resources.vault_scan_foreign
import io.github.zimbrel.qorvel.resources.vault_scan_newer
import io.github.zimbrel.qorvel.resources.vault_scan_of_a_new_one
import io.github.zimbrel.qorvel.resources.vault_scan_over
import io.github.zimbrel.qorvel.resources.vault_shown_nobody
import io.github.zimbrel.qorvel.resources.vault_shown_taken
import io.github.zimbrel.qorvel.resources.vault_shown_used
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
import kotlinx.coroutines.flow.StateFlow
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

    /** Where the storage is, as the QR code [qrCode] that was read by the camera says. Nothing is asked of it. */
    suspend fun originOf(qrCode: String): CodeOrigin

    /** As [meet], for the device whose QR code [qrCode] was read by the camera, once the user agreed to go where it leads ([originOf]). */
    suspend fun scan(qrCode: String, isInPlace: Boolean): Meeting

    /** A QR code for a device of the vault to read, by which that one says where the storage is. Nothing is asked of any storage meanwhile. */
    suspend fun showCode(isInPlace: Boolean): CodeShowing

    /** Those that let this device in after the user had asked from here that they leave, as long as the user did not [settleHost]. */
    val hosts: Flow<List<VaultMember>>

    /** Whether [host] is to leave the vault still. */
    suspend fun settleHost(host: String, isToLeave: Boolean)
}

/** What a short code, or a QR code, led to. */
sealed interface Meeting {
    /** The caller closes [device]. */
    class Met(val device: OtherDevice) : Meeting

    class Refused(val why: StringResource) : Meeting

    /** What was read is another QR code than the one that is looked for: that one may come next. */
    class NotThatCode(val why: StringResource) : Meeting
}

/** What a QR code that was read says before anything is asked of anybody. */
sealed interface CodeOrigin {
    class Found(val origin: String) : CodeOrigin

    /** As [Meeting.NotThatCode]. */
    class NotThatCode(val why: StringResource) : CodeOrigin
}

sealed interface CodeShowing {
    /** The caller closes [code]. */
    class Shown(val code: QrToRead) : CodeShowing

    class Refused(val why: StringResource) : CodeShowing
}

/** One QR code on the screen, as [ShownCode] is: good for a few minutes and for one attempt. [listen], [keep] and [meetAt] are never called together, and throw nothing of the storage. */
interface QrToRead : AutoCloseable {
    /** Holds a secret: for the screen alone. */
    val text: String

    /** Whether a device read it, and an attempt is under way. */
    val isAnswered: StateFlow<Boolean>

    /** Waits for the device that reads it to say where the storage is. */
    suspend fun listen(): CodeOutcome

    /** Waits for its end, with nobody listened to, while the user types an address. */
    suspend fun keep(): CodeOutcome

    /** By the storage at [origin], which the user typed. */
    suspend fun meetAt(origin: String): CodeOutcome

    /** It is shown no more: closed, with all that was kept for it. It throws nothing. */
    suspend fun giveUp()
}

/** What a [QrToRead] led to. But for [StillGood], it is over. */
sealed interface CodeOutcome {
    /** The caller closes [device]. */
    class Met(val device: OtherDevice) : CodeOutcome

    /** Nobody read it in time. */
    data object Expired : CodeOutcome

    /** Another one is to be shown, and [why]. */
    class Another(val why: StringResource) : CodeOutcome

    /** Nothing was asked yet, and [why]: another address may do. */
    class StillGood(val why: StringResource) : CodeOutcome
}

/** A device that says that it is of the vault: [code] is to be compared with what it shows. */
interface OtherDevice : AutoCloseable {
    val code: String

    /** That of the storage that it goes by. */
    val origin: String

    /** Whether the user is to say here too that both codes are the same: they do on the other one alone where this one read its QR code. */
    val asksUser: Boolean

    /** After a yes on this device, where it [asksUser]: waits for the one on the other, and makes this device one of the vault. Null when it is, else why it is not. */
    suspend fun join(): StringResource?

    /** After a no, or when the user leaves. It throws nothing of the storage. */
    suspend fun refuse()
}

/**
 * The [Storages] as this device, [description], reaches them, none of which writes anything of the vault before [exchange] is over ([aside]). [creationAt] and [recoveryAt] give what talks
 * to the one at an origin, which this package does not know how to make, as [guestAt] does for a device that types a short code and [toldGuestAt] for one that was told where to go; they bound the time of each request. [by] gives the PINs that
 * were given: a vault comes here by that of an adult who has one alone.
 */
fun deviceStorages(
    exchange: StoppableExchange,
    put: VaultOnStorage,
    join: JoinByWords,
    pairing: JoinByShortCode,
    showing: JoinByShownCode,
    hosts: HostsInQuestion,
    description: DeviceDescription,
    creationAt: (origin: String) -> CreationStorage,
    recoveryAt: (origin: String) -> RecoveryStorage,
    guestAt: (origin: String) -> GuestStorage,
    toldGuestAt: (origin: String) -> GuestStorage,
    by: () -> List<PinPass> = { emptyList() },
): Storages = DeviceStorages(put, join, pairing, showing, hosts, description, creationAt, recoveryAt, guestAt, toldGuestAt, by).aside(exchange)

private class DeviceStorages(
    private val put: VaultOnStorage,
    private val join: JoinByWords,
    private val pairing: JoinByShortCode,
    private val showing: JoinByShownCode,
    private val inQuestion: HostsInQuestion,
    private val description: DeviceDescription,
    private val creationAt: (origin: String) -> CreationStorage,
    private val recoveryAt: (origin: String) -> RecoveryStorage,
    private val guestAt: (origin: String) -> GuestStorage,
    private val toldGuestAt: (origin: String) -> GuestStorage,
    private val by: () -> List<PinPass>,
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
        override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean) = when (val outcome = found.join(description, without, confirmed, along, by())) {
            is JoinOutcome.Done -> RestoreOutcome.RESTORED
            is JoinOutcome.Refused -> outcome.why
            JoinOutcome.NotTheVault -> RestoreOutcome.DAMAGED
        }
    }

    override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting =
        meeting(Res.string.vault_code_over) { pairing.meet(guestAt(origin), origin, code, description, isInPlace, by()) }

    override suspend fun scan(qrCode: String, isInPlace: Boolean): Meeting = meeting(Res.string.vault_scan_over) { pairing.scan(qrCode, toldGuestAt, description, isInPlace, by()) }

    private suspend fun meeting(over: StringResource, read: suspend () -> CodeReading): Meeting {
        val reading = try {
            read()
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return Meeting.Refused(Res.string.vault_storage_no_answer)
        }
        return when (reading) {
            is CodeReading.Met -> Meeting.Met(Met(reading.device, over))
            CodeReading.UnusableOrigin -> Meeting.Refused(Res.string.vault_storage_address_wrong)
            // The letters of the screen give no other.
            CodeReading.WrongCode, CodeReading.Over -> Meeting.Refused(over)
            CodeReading.Spoiled -> Meeting.Refused(Res.string.vault_code_spoiled)
            is CodeReading.Refused -> Meeting.Refused(checkNotNull(reading.why.asRefusalOfStorage()))
            is CodeReading.WrongQrCode -> Meeting.NotThatCode(reading.why.said())
        }
    }

    override suspend fun originOf(qrCode: String): CodeOrigin = when (val reading = pairing.originOf(qrCode)) {
        is OriginReading.At -> CodeOrigin.Found(reading.origin)
        is OriginReading.WrongQrCode -> CodeOrigin.NotThatCode(reading.why.said())
    }

    private fun WrongQr.said() = when (this) {
        WrongQr.FOREIGN -> Res.string.vault_scan_foreign
        WrongQr.OTHER_SIDE -> Res.string.vault_scan_of_a_new_one
        WrongQr.NEWER -> Res.string.vault_scan_newer
    }

    override suspend fun showCode(isInPlace: Boolean): CodeShowing = when (val shown = showing.show(description, isInPlace, by())) {
        is CodeToShow.Shown -> CodeShowing.Shown(Code(shown.code))
        is CodeToShow.Refused -> CodeShowing.Refused(checkNotNull(shown.why.asRefusalOfStorage()))
    }

    private class Code(private val shown: ShownCode) : QrToRead, AutoCloseable by shown {
        override val text get() = shown.qrCode
        override val isAnswered get() = shown.isAnswered

        override suspend fun listen() = shown.listen().asOutcome()

        override suspend fun keep(): CodeOutcome {
            shown.keep()
            return CodeOutcome.Expired
        }

        override suspend fun meetAt(origin: String): CodeOutcome = try {
            shown.meetAt(origin).asOutcome()
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            CodeOutcome.StillGood(Res.string.vault_storage_no_answer)
        }

        override suspend fun giveUp() = shown.giveUp()

        private fun ShownReading.asOutcome(): CodeOutcome = when (this) {
            is ShownReading.Met -> CodeOutcome.Met(Met(device, Res.string.vault_scan_over))
            ShownReading.Expired -> CodeOutcome.Expired
            ShownReading.Used -> CodeOutcome.Another(Res.string.vault_shown_used)
            ShownReading.SomebodyElse -> CodeOutcome.Another(Res.string.vault_shown_taken)
            ShownReading.NobodyThere -> CodeOutcome.StillGood(Res.string.vault_shown_nobody)
            ShownReading.UnusableOrigin -> CodeOutcome.StillGood(Res.string.vault_storage_address_wrong)
        }
    }

    override val hosts get() = inQuestion.all

    override suspend fun settleHost(host: String, isToLeave: Boolean) = if (isToLeave) inQuestion.remove(host) else inQuestion.keep(host)

    /** [over] is said once its attempt leads nowhere any more. */
    private class Met(private val device: MetDevice, private val over: StringResource) : OtherDevice, AutoCloseable by device {
        override val code get() = device.code
        override val origin get() = device.storageOrigin
        override val asksUser get() = device.asksUser

        override suspend fun join(): StringResource? = try {
            when (val outcome = device.join()) {
                is JoinOutcome.Done -> null
                is JoinOutcome.Refused -> outcome.why.asRefusalOfStorage()
                JoinOutcome.NotTheVault -> Res.string.vault_code_spoiled
            }
        } catch (_: PairingOverException) {
            over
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
