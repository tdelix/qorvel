package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.AcceptedGuest
import io.github.zimbrel.qorvel.core.crypto.HostAgreement
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.MAX_DEVICES_BY_DEVICE
import io.github.zimbrel.qorvel.core.crypto.PairingHost
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.ShortCode
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.sync.AdmitOutcome
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** How many devices a vault takes from its devices, those that lost their place included. Past it, one more joins with the 24 words. */
const val MOST_DEVICES = MAX_DEVICES_BY_DEVICE

/**
 * What a device of the vault asks of its storage to add another one (`pairing-v1.md` § 2). But for [open] and [close], each call throws [PairingOverException] once the mailbox is gone;
 * what is thrown says neither a mailbox nor a token.
 */
interface HostStorage {
    /** Throws a [PairingUnderWayException] while the storage waits for a device already. */
    suspend fun open(mailbox: String)

    /** Waits for the first message of the other device. */
    suspend fun commitment(mailbox: String): ByteArray

    suspend fun respond(mailbox: String, response: ByteArray)

    /** Waits for its second one. */
    suspend fun reveal(mailbox: String): ByteArray

    /** Has the storage give [device], which the keyring has, a token, against the hash of the one that it will show. It returns when the device has one already by a former call, even once the mailbox is gone. */
    suspend fun approve(mailbox: String, device: String, enrolmentTokenHash: ByteArray)

    /** Whether the mailbox is there still: neither closed by the other device nor expired. It throws no [PairingOverException]. */
    suspend fun isOpen(mailbox: String): Boolean

    suspend fun close(mailbox: String)

    /** The user asks, and waits: a storage that was left alone for a while is asked at once. */
    fun askAgain()
}

/** The storage waits already for a device that this one lets in, or for too many: one more code cannot be shown yet. */
class PairingUnderWayException : Exception("another pairing is under way")

/** A code on the screen of a device of the vault, for the one to add: either [qrCode] or [shortCode]. Both are for that screen alone, never for a journal. */
interface DeviceInvitation {
    /** The text of a QR code, which holds a secret. */
    val qrCode: String?

    /** In two groups. */
    val shortCode: String?

    /** Waits for the device that reads or types it, for as long as it is good. Called once. Cancelled, it closes the mailbox. It throws what the storage throws. */
    suspend fun meet(): InvitationReading
}

/** What became of a [DeviceInvitation]. Nothing changed in the vault. */
sealed interface InvitationReading {
    class Met(val device: InvitedDevice) : InvitationReading

    /** Nobody came in time, or whoever came gave up. */
    data object Over : InvitationReading

    /** What came is not what a device sends. */
    data object Spoiled : InvitationReading

    /** The vault has, or had, a device of these keys: the other one has to come with new ones. */
    data object Known : InvitationReading
}

/** The device that came, whoever that is: only the user can tell, by the [code] that it shows too. It is not of the vault before [letIn]. */
interface InvitedDevice {
    /** What names it in the vault, once it is there. */
    val id: String

    /** As it calls itself: it proves nothing. */
    val name: String

    /** Six digits. */
    val code: String

    /** Returns once the mailbox is gone: the question is to be taken back then, for a yes would lead nowhere. */
    suspend fun awaitEnd()

    /**
     * The user said on this device that both show the same code: the only way into the vault. It goes on to its end even as the app is left, and throws nothing of the storage.
     * After [LetInOutcome.UNANSWERED] and [LetInOutcome.CHANGED], it can be called again; once the mailbox is gone, that only looks at what the first one did.
     */
    suspend fun letIn(): LetInOutcome

    /** The user said no, or left. Nothing is added from then on. It throws nothing of the storage. */
    suspend fun refuse()
}

enum class LetInOutcome {
    ADMITTED,

    /** It has its place, and the storage gives it no token any more: it is to be taken out, then added again. */
    ADMITTED_WITHOUT_TOKEN,

    /** The mailbox was gone before the yes: nothing was added. */
    OVER,

    /** The storage did not answer: it may be in the vault, or not. */
    UNANSWERED,

    /** As [InvitationReading.Known]. */
    KNOWN,

    /** There are [MOST_DEVICES]. */
    FULL,

    /** The user has something to settle first. */
    KEYRING_BEHIND,

    /** The others change the vault again and again. */
    CHANGED,
    NO_VAULT,
}

/** Adds a device to the vault of this one, by a QR code or by a short code. It asks the storage as long as it runs and no longer, for the five minutes of a mailbox at most. */
internal class LetInByPairing(private val household: HouseholdVault, private val ioContext: CoroutineContext, private val time: TimeSource = TimeSource.Monotonic) {
    /** The mailbox that the storage waits by, which takes no other one of this device meanwhile. Null once it was let go, or once the device that came has its place. */
    private val waitedBy = MutableStateFlow<String?>(null)

    /**
     * [admit] is that of the engine that exchanges with [storage], at [origin], and [bringUpToDate] waits for one more exchange of it. The code is good as this returns. It throws what
     * the storage throws.
     */
    suspend fun invite(
        storage: HostStorage,
        origin: StorageOrigin,
        isTyped: Boolean,
        bringUpToDate: suspend () -> Unit,
        admit: suspend (AcceptedGuest, approve: suspend (String, ByteArray) -> Unit) -> AdmitOutcome,
    ): DeviceInvitation {
        // Whoever left the former code may ask for this one before the storage let go of it.
        withTimeoutOrNull(LETTING_GO) { waitedBy.first { it == null } }
        var opened: PairingHost? = null
        val to = InvitedTo(household, storage, time.markNow() + JoinByShortCode.MAILBOX_LIFE, ioContext, waitedBy, bringUpToDate, admit)
        try {
            return withContext(ioContext) {
                Libsodium.load()
                val code = if (isTyped) ShortCode.draw() else null
                val host = checkNotNull(household.open()) { "no vault" }.use { vault ->
                    val devices = vault.keyring.body.devices
                    if (code == null) PairingHost.showingCode(vault.keyring.vault, origin, devices, vault.author) else PairingHost.showingShortCode(code, vault.keyring.vault, origin, devices, vault.author)
                }
                opened = host
                waitedBy.value = "${host.mailbox}"
                storage.open("${host.mailbox}")
                Invitation(host, host.link, code?.shown, to)
            }
        } catch (e: Exception) {
            // The storage may have opened it all the same, and whoever was left meanwhile does not close it.
            opened?.let {
                it.close()
                to.letGo("${it.mailbox}")
            }
            throw e
        }
    }

    private companion object {
        /** A little more than [LAST_WORD], after which it is let go whatever the storage says. */
        val LETTING_GO = 6.seconds
    }
}

/** The vault that a device is let in, as [LetInByPairing.invite] was given it, until [end]. */
private class InvitedTo(
    val household: HouseholdVault,
    val storage: HostStorage,
    val end: TimeMark,
    val ioContext: CoroutineContext,
    private val waitedBy: MutableStateFlow<String?>,
    val bringUpToDate: suspend () -> Unit,
    val admit: suspend (AcceptedGuest, suspend (String, ByteArray) -> Unit) -> AdmitOutcome,
) {
    /** The other device learns at once that the attempt is over, even as the app is left. The mailbox goes by itself when the storage cannot be reached. */
    suspend fun letGo(mailbox: String): Unit = withContext(NonCancellable) {
        withTimeoutOrNull(LAST_WORD) {
            try {
                storage.close(mailbox)
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                // It is gone already, or will be.
            }
        }
        leaveOpen(mailbox)
    }

    /** Whether or not it is open still, nobody here waits by [mailbox] any more. */
    fun leaveOpen(mailbox: String) {
        waitedBy.compareAndSet(mailbox, null)
    }
}

private class Invitation(private val host: PairingHost, override val qrCode: String?, override val shortCode: String?, private val to: InvitedTo) : DeviceInvitation {
    private val storage = to.storage

    override suspend fun meet(): InvitationReading {
        val mailbox = "${host.mailbox}"
        var isMet = false
        try {
            val device = withContext(to.ioContext) {
                withTimeoutOrNull(to.end.left()) {
                    storage.respond(mailbox, host.answer(storage.commitment(mailbox)))
                    host.agree(storage.reveal(mailbox))
                }?.let { Invited(it, mailbox, to) }
            } ?: return InvitationReading.Over
            // Whoever was left meanwhile does not get here, and nobody else would close the mailbox.
            isMet = true
            return InvitationReading.Met(device)
        } catch (_: PairingOverException) {
            return InvitationReading.Over
        } catch (e: RefusedBytesException) {
            return if (e.check == RefusedBytesException.Check.KNOWN) InvitationReading.Known else InvitationReading.Spoiled
        } finally {
            host.close()
            if (!isMet) to.letGo(mailbox)
        }
    }

    override fun toString(): String = "DeviceInvitation(hidden)"
}

private class Invited(agreement: HostAgreement, private val mailbox: String, private val to: InvitedTo) : InvitedDevice {
    private val storage = to.storage
    private val guest = agreement.accept()
    private val using = Mutex()

    @Volatile
    private var isEnded = false

    /** It was to be let in once: the keyring may have it, whatever the storage said since. */
    private var isAsked = false

    override val id = "${guest.device.identifier}"
    override val name = agreement.guestName.unquoted()
    override val code = agreement.code

    override suspend fun awaitEnd() {
        withTimeoutOrNull(to.end.left()) {
            while (isThere() != false) delay(LOOKING_AGAIN)
        }
    }

    /** Null when the storage does not say. */
    private suspend fun isThere(): Boolean? = try {
        storage.isOpen(mailbox)
    } catch (_: Exception) {
        // One that took too long is a failure like another.
        currentCoroutineContext().ensureActive()
        null
    }

    override suspend fun letIn(): LetInOutcome = withContext(NonCancellable + to.ioContext) {
        using.withLock {
            storage.askAgain()
            val outcome = withTimeoutOrNull(LETTING_IN) { letInNow() } ?: LetInOutcome.UNANSWERED
            if (outcome != LetInOutcome.UNANSWERED && outcome != LetInOutcome.CHANGED) {
                isEnded = true
                // Whoever has its place comes for its token there.
                if (outcome != LetInOutcome.ADMITTED) to.letGo(mailbox) else to.leaveOpen(mailbox)
            }
            outcome
        }
    }

    private suspend fun letInNow(): LetInOutcome {
        // In the keyring without a mailbox, it would have its place and no way to use it.
        val isThere = if (isEnded || to.end.hasPassedNow()) false else isThere() ?: return LetInOutcome.UNANSWERED
        if (!isThere) return if (isAsked) whatWasDone() else LetInOutcome.OVER
        isAsked = true
        return reaching {
            when (to.admit(guest) { device, hash -> storage.approve(mailbox, device, hash) }) {
                AdmitOutcome.ADMITTED -> LetInOutcome.ADMITTED
                AdmitOutcome.KNOWN -> LetInOutcome.KNOWN
                AdmitOutcome.FULL -> LetInOutcome.FULL
                AdmitOutcome.KEYRING_BEHIND -> LetInOutcome.KEYRING_BEHIND
                AdmitOutcome.CHANGED -> LetInOutcome.CHANGED
                AdmitOutcome.NO_VAULT -> LetInOutcome.NO_VAULT
            }
        }
    }

    /** What came of a yes whose answer was lost, once it is too late for another one: the keyring says it, and is not written. */
    private suspend fun whatWasDone(): LetInOutcome {
        // The storage lets nobody else have a token by it.
        to.letGo(mailbox)
        to.bringUpToDate()
        val hasItsPlace = to.household.open()?.use { vault -> vault.keyring.body.devices.any { it.isActive && it.isGuest() } } ?: return LetInOutcome.NO_VAULT
        if (!hasItsPlace) return LetInOutcome.OVER
        return reaching {
            storage.approve(mailbox, id, guest.enrolmentTokenHash)
            LetInOutcome.ADMITTED
        }
    }

    private fun KeyringDevice.isGuest() =
        identifier == guest.device.identifier && sealingKey.contentEquals(guest.device.sealingKey) && signingKey.contentEquals(guest.device.signingKey)

    private suspend fun reaching(act: suspend () -> LetInOutcome): LetInOutcome = try {
        act()
    } catch (_: PairingOverException) {
        // The keyring comes before the token.
        LetInOutcome.ADMITTED_WITHOUT_TOKEN
    } catch (_: Exception) {
        // A request that took too long is a failure like another.
        currentCoroutineContext().ensureActive()
        LetInOutcome.UNANSWERED
    }

    override suspend fun refuse() {
        isEnded = true
        to.letGo(mailbox)
    }

    override fun toString(): String = "InvitedDevice(hidden)"

    private companion object {
        val LOOKING_AGAIN = 5.seconds

        /** An exchange under way ends first. */
        val LETTING_IN = 60.seconds
    }
}

private fun TimeMark.left(): Duration = (-elapsedNow()).coerceAtLeast(Duration.ZERO)

private val LAST_WORD = 5.seconds
