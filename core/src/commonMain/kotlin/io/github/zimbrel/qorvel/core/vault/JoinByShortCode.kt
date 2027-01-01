package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.GuestAgreement
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.PairingCase
import io.github.zimbrel.qorvel.core.crypto.PairingGuest
import io.github.zimbrel.qorvel.core.crypto.PairingLink
import io.github.zimbrel.qorvel.core.crypto.QrText
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.ShortCode
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.isStorageOrigin
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.PinPass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The mailbox of an attempt is gone: closed, expired, never there, or filled by somebody else. The attempt is over, and another one takes a new code. */
open class PairingOverException(message: String) : Exception(message)

/** What a new device finds where the first message of an attempt goes. */
enum class FirstSlot { EMPTY, FILLED, NO_MAILBOX }

/** What a new device asks of a storage: the mailbox of an attempt (`pairing-v1.md` § 2), then its token. */
interface GuestStorage : PairedStorage {
    /** Looks where the first message goes, and leaves nothing. */
    suspend fun look(mailbox: String): FirstSlot

    /** Leaves the first message. Whoever has the token of hash [closeTokenHash] can close the mailbox. It throws [PairingOverException] when there is no such mailbox. */
    suspend fun commit(mailbox: String, commitment: ByteArray, closeTokenHash: ByteArray)

    /** Waits for the answer of the other device. */
    suspend fun response(mailbox: String): ByteArray

    suspend fun reveal(mailbox: String, reveal: ByteArray)

    suspend fun giveUp(mailbox: String, closeToken: ByteArray)
}

/** Why a QR code is not the one that was asked for. */
enum class WrongQr {
    /** It is none of this app. */
    FOREIGN,

    /** It is one of the other side: that of a device of a vault where that of a new one is asked for, or the reverse. */
    OTHER_SIDE,

    /** A later version of the app shows it. */
    NEWER,
}

/** Of [qrCode], which was refused as [refused]. */
internal fun wrongQr(qrCode: String, refused: RefusedBytesException, other: PairingCase): WrongQr {
    if (refused.check == RefusedBytesException.Check.VERSION) return WrongQr.NEWER
    val bytes = QrText.read(qrCode) ?: return WrongQr.FOREIGN
    return if (bytes.size > 1 && bytes[1] == other.byte) WrongQr.OTHER_SIDE else WrongQr.FOREIGN
}

/** What a code read or typed on this device leads to. Nothing is written of a vault yet. */
sealed interface CodeReading {
    /** The other device answered. The caller closes [device], joined or not. */
    class Met(val device: MetDevice) : CodeReading

    /** What was typed is no short code. */
    data object WrongCode : CodeReading

    /** What was read is not the QR code of a device of a vault. */
    data class WrongQrCode(val why: WrongQr) : CodeReading
    data object UnusableOrigin : CodeReading

    /** No device shows this code any more, on this storage, or none answered in time. */
    data object Over : CodeReading

    /** What was answered is not what another device answers. */
    data object Spoiled : CodeReading

    /** This device cannot be put in a vault: the reason is that of [RestoreOutcome]. */
    data class Refused(val why: RestoreOutcome) : CodeReading
}

/** What the QR code of a device of a vault says of its storage. */
sealed interface OriginReading {
    data class At(val origin: String) : OriginReading

    data class WrongQrCode(val why: WrongQr) : OriginReading
}

/** What a short code is typed from. */
object ShortCodes {
    /** None of them is taken for another. */
    const val CHARACTERS = ShortCode.ALPHABET
    const val LENGTH = ShortCode.LENGTH

    /** It is shown by groups of so many. */
    const val GROUP = ShortCode.GROUP
}

/**
 * Adds this device to a vault by the short code that a device of that vault shows, on a storage chosen here (`pairing-v1.md`, case 3), or by its QR code (case 1): [meet] or [scan], then
 * [MetDevice.join] once the user said on this device that both show the same code.
 *
 * It asks the storage as long as it runs and no longer, one attempt at a time and for the five minutes of a mailbox at most.
 */
class JoinByShortCode(database: QorvelDatabase, household: HouseholdVault, clock: Clock, private val ioContext: CoroutineContext) {
    private val joining = JoinByPairing(database, household, clock, ioContext)

    /**
     * [code] as typed; [origin] as `format-v1.md` § 2 writes it: the other device has to reach the storage by the same one, or the codes to compare differ.
     * [isInPlace] as in [JoinByWords.read], and [by] as in [JoinableVault.join]. It throws what the storage throws.
     */
    suspend fun meet(storage: GuestStorage, origin: String, code: String, description: DeviceDescription, isInPlace: Boolean = false, by: List<PinPass> = emptyList()): CodeReading {
        withContext(ioContext) { Libsodium.load() }
        if (!isStorageOrigin(origin)) return CodeReading.UnusableOrigin
        val shown = ShortCode.read(code) ?: return CodeReading.WrongCode
        val presented = joining.present(description, isInPlace, by = by)
            ?: return CodeReading.Refused(joining.whyNotPresented(isInPlace, by))
        return joining.meet(PairingGuest.typing(shown, StorageOrigin(origin), presented.device), presented, StorageOrigin(origin), storage)
    }

    /** Where the QR code [read] on a device of the vault leads to, for the user to say whether this one goes there: nobody is asked anything, and nothing is drawn. */
    suspend fun originOf(read: String): OriginReading = withContext(ioContext) {
        Libsodium.load()
        try {
            OriginReading.At(PairingLink.parse(read).origin.value)
        } catch (e: RefusedBytesException) {
            OriginReading.WrongQrCode(wrongQr(read, e, other = PairingCase.GUEST_SHOWS_QR))
        }
    }

    /**
     * The same by the QR code [read] on a device of the vault, which says where its storage is: [storageAt] makes what talks to it. Whoever answers has the key that this code shows: the user compares nothing
     * here, and says yes to the code on the other device alone. Whether this one goes to that storage at all was asked before ([originOf]).
     */
    suspend fun scan(read: String, storageAt: (origin: String) -> GuestStorage, description: DeviceDescription, isInPlace: Boolean = false, by: List<PinPass> = emptyList()): CodeReading {
        withContext(ioContext) { Libsodium.load() }
        // Before this device draws anything for it.
        val origin = try {
            PairingLink.parse(read).origin
        } catch (e: RefusedBytesException) {
            return CodeReading.WrongQrCode(wrongQr(read, e, other = PairingCase.GUEST_SHOWS_QR))
        }
        val presented = joining.present(description, isInPlace, by = by)
            ?: return CodeReading.Refused(joining.whyNotPresented(isInPlace, by))
        return joining.meet(PairingGuest.scan(read, presented.device), presented, origin, storageAt(origin.value))
    }

    internal companion object {
        val MAILBOX_LIFE = 5.minutes
        const val CLOSE_TOKEN_BYTES = 32
    }
}

/** The messages of [guest], this device [presented], in its mailbox on [storage], as long as that one lives. It ends the attempt in any case, and the keys of one that met nobody are kept no longer. It throws what the storage throws. */
internal suspend fun JoinByPairing.meet(guest: PairingGuest, presented: PresentedDevice, origin: StorageOrigin, storage: GuestStorage): CodeReading {
    guest.use {
        val mailbox = "${guest.mailbox}"
        val closeToken = randomBytes(JoinByShortCode.CLOSE_TOKEN_BYTES)
        var isOpen = false
        var isMet = false
        return try {
            withTimeoutOrNull(JoinByShortCode.MAILBOX_LIFE) {
                storage.commit(mailbox, guest.commitment, sha256(closeToken))
                isOpen = true
                storage.reveal(mailbox, guest.reveal(storage.response(mailbox)))
            } ?: return CodeReading.Over
            val met = MetDevice(this, presented, guest.agree(), guest.mailbox, origin, closeToken, storage)
            isOpen = false
            isMet = true
            CodeReading.Met(met)
        } catch (_: PairingOverException) {
            CodeReading.Over
        } catch (_: RefusedBytesException) {
            CodeReading.Spoiled
        } finally {
            if (!isMet) forget(presented)
            if (isOpen) storage.letGo(mailbox, closeToken)
        }
    }
}

/** Has the other device know at once that the attempt is over, even as the app is left. The mailbox goes by itself when the storage cannot be reached. */
private suspend fun GuestStorage.letGo(mailbox: String, closeToken: ByteArray): Unit = withContext(NonCancellable) {
    withTimeoutOrNull(LAST_WORD) {
        try {
            giveUp(mailbox, closeToken)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // It is gone already, or will be.
        }
    }
}

private val LAST_WORD = 5.seconds

/** The device that answered, whoever that is: only the user can tell, by the [code] that it shows. */
class MetDevice internal constructor(
    private val joining: JoinByPairing,
    private val presented: PresentedDevice,
    private val agreement: GuestAgreement,
    private val mailbox: Identifier,
    private val origin: StorageOrigin,
    private val closeToken: ByteArray,
    private val storage: GuestStorage,
) : AutoCloseable {
    private val using = Mutex()

    @Volatile
    private var isClosed = false

    /** Six digits, to compare with those of the other device. */
    val code: String get() = agreement.code

    /** Whether the user is to say here too that both codes are the same, before anything else. */
    val asksUser: Boolean get() = agreement.asksUser

    /** The address of the storage that this goes by. */
    val storageOrigin: String get() = origin.value

    /**
     * The user said on this device that the codes are the same. This device is of the vault once they said so on the other one too, which it waits for. It
     * throws what the storage throws, [PairingOverException] when the mailbox is gone; after any other failure it can be called again. The keys of an attempt that led to no vault, and never will,
     * are kept no longer.
     */
    suspend fun join(): JoinOutcome {
        var isOver = false
        try {
            return using.withLock {
                check(!isClosed) { "closed already" }
                joining.join(presented, agreement.join(userSaidYes = true), mailbox, origin, Bounded())
            }.also { isOver = it !is JoinOutcome.Done }
        } catch (e: PairingOverException) {
            isOver = true
            throw e
        } finally {
            if (isClosed) wipe()
            if (isOver) joining.forget(presented)
        }
    }

    /** The user said that the codes differ, or left. The mailbox is closed, nothing else is sent, and the keys of this attempt are kept no longer. It never throws what the storage does. */
    suspend fun refuse() {
        close()
        joining.forget(presented)
        storage.letGo("$mailbox", closeToken)
    }

    override fun close() {
        isClosed = true
        wipe()
    }

    /** Leaves it to [join] while it runs. */
    private fun wipe() {
        if (using.tryLock()) {
            agreement.close()
            using.unlock()
        }
    }

    override fun toString(): String = "MetDevice(hidden)"

    /** A storage that is down would be asked again long after the mailbox is gone. */
    private inner class Bounded : PairedStorage by storage {
        override suspend fun enrol(mailbox: String, enrolmentToken: ByteArray): String =
            withTimeoutOrNull(JoinByShortCode.MAILBOX_LIFE) { storage.enrol(mailbox, enrolmentToken) } ?: throw PairingOverException("no answer in time")
    }
}
