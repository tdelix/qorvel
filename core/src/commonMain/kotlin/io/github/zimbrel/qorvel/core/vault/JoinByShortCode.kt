package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.GuestAgreement
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.PairingGuest
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.ShortCode
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.isStorageOrigin
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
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

/** What a new device without a camera asks of a storage: the mailbox that a short code names (`pairing-v1.md` § 2), then its token. */
interface GuestStorage : PairedStorage {
    /** Leaves the first message. Whoever has the token of hash [closeTokenHash] can close the mailbox. It throws [PairingOverException] when there is no such mailbox. */
    suspend fun commit(mailbox: String, commitment: ByteArray, closeTokenHash: ByteArray)

    /** Waits for the answer of the other device. */
    suspend fun response(mailbox: String): ByteArray

    suspend fun reveal(mailbox: String, reveal: ByteArray)

    suspend fun giveUp(mailbox: String, closeToken: ByteArray)
}

/** What a short code typed on this device leads to. Nothing is written of a vault yet. */
sealed interface CodeReading {
    /** The other device answered. The caller closes [device], joined or not. */
    class Met(val device: MetDevice) : CodeReading

    /** What was typed is no short code. */
    data object WrongCode : CodeReading
    data object UnusableOrigin : CodeReading

    /** No device shows this code any more, on this storage, or none answered in time. */
    data object Over : CodeReading

    /** What was answered is not what another device answers. */
    data object Spoiled : CodeReading

    /** This device cannot be put in a vault: the reason is that of [RestoreOutcome]. */
    data class Refused(val why: RestoreOutcome) : CodeReading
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
 * Adds this device to a vault by the short code that a device of that vault shows, on a storage chosen here (`pairing-v1.md`, case 3): [meet], then
 * [MetDevice.join] once the user said on this device that both show the same code.
 *
 * It asks the storage as long as it runs and no longer, one attempt at a time and for the five minutes of a mailbox at most.
 */
class JoinByShortCode(database: QorvelDatabase, private val household: HouseholdVault, clock: Clock, private val ioContext: CoroutineContext) {
    private val joining = JoinByPairing(database, household, clock, ioContext)

    /**
     * [code] as typed; [origin] as `format-v1.md` § 2 writes it: the other device has to reach the storage by the same one, or the codes to compare differ.
     * [isInPlace] as in [JoinByWords.read]. It throws what the storage throws.
     */
    suspend fun meet(storage: GuestStorage, origin: String, code: String, description: DeviceDescription, isInPlace: Boolean = false): CodeReading {
        withContext(ioContext) { Libsodium.load() }
        if (!isStorageOrigin(origin)) return CodeReading.UnusableOrigin
        val shown = ShortCode.read(code) ?: return CodeReading.WrongCode
        val presented = joining.present(description, isInPlace)
            ?: return CodeReading.Refused(if (household.state() == VaultState.KEYS_NOT_KEPT) RestoreOutcome.KEYS_NOT_KEPT else RestoreOutcome.HAS_VAULT)
        return PairingGuest.typing(shown, StorageOrigin(origin), presented.device).use { guest ->
            val mailbox = "${guest.mailbox}"
            val closeToken = randomBytes(CLOSE_TOKEN_BYTES)
            var isOpen = false
            try {
                withTimeoutOrNull(MAILBOX_LIFE) {
                    storage.commit(mailbox, guest.commitment, sha256(closeToken))
                    isOpen = true
                    storage.reveal(mailbox, guest.reveal(storage.response(mailbox)))
                } ?: return CodeReading.Over
                val met = MetDevice(joining, presented, guest.agree(), guest.mailbox, StorageOrigin(origin), closeToken, storage)
                isOpen = false
                CodeReading.Met(met)
            } catch (_: PairingOverException) {
                CodeReading.Over
            } catch (_: RefusedBytesException) {
                CodeReading.Spoiled
            } finally {
                if (isOpen) storage.letGo(mailbox, closeToken)
            }
        }
    }

    internal companion object {
        val MAILBOX_LIFE = 5.minutes
        const val CLOSE_TOKEN_BYTES = 32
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

    /**
     * The user said on this device that the codes are the same. This device is of the vault once they said so on the other one too, which it waits for. It
     * throws what the storage throws, [PairingOverException] when the mailbox is gone; after any other failure it can be called again.
     */
    suspend fun join(): JoinOutcome {
        try {
            return using.withLock {
                check(!isClosed) { "closed already" }
                joining.join(presented, agreement.join(userSaidYes = true), mailbox, origin, Bounded())
            }
        } finally {
            if (isClosed) wipe()
        }
    }

    /** The user said that the codes differ, or left. The mailbox is closed, and nothing else is sent. It never throws what the storage does. */
    suspend fun refuse() {
        close()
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
