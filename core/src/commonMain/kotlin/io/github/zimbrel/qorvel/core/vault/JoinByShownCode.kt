package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.LanPlace
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.PairingGuest
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.ShownCodeOfGuest
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.isAddressAtHome
import io.github.zimbrel.qorvel.core.crypto.isStorageOrigin
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.PinPass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What this device is to show for one of a vault to let it in. */
sealed interface CodeToShow {
    /** The caller closes [code]. */
    class Shown(val code: ShownCode) : CodeToShow

    /** This device cannot be put in a vault. */
    data class Refused(val why: RestoreOutcome) : CodeToShow
}

/** What a [ShownCode] led to. But for [Met], this one is over, and is shown no more. */
sealed interface ShownReading {
    /** The other device answered, on the storage that [MetDevice.storageOrigin] says. The caller closes [device], joined or not. */
    class Met(val device: MetDevice) : ShownReading

    /** Nobody read it in time. */
    data object Expired : ShownReading

    /** Somebody did, and nothing came of it. */
    data object Used : ShownReading

    /** Somebody else came before, on the storage whose address was typed. */
    data object SomebodyElse : ShownReading

    /** What was typed is no address of a storage: the code is good still. */
    data object UnusableOrigin : ShownReading

    /** A storage is there, and no device of a vault waits on it: the user looks at the address again, and the code is good still. */
    data object NobodyThere : ShownReading
}

/**
 * Adds this device to a vault by a QR code that it shows and that a device of that vault reads (`pairing-v1.md`, case 2). That one tells where the storage is over the local [network], or shows the user the
 * address to type here.
 *
 * It asks a storage only once one is known by either way, and for as long as it runs.
 *
 * @param network null where there is none to use: the address is typed then.
 * @param storageAt what talks to the storage at an origin that this device was told: it follows no redirection.
 * @param searching how long a device of a vault is looked for on the storage whose address was typed, before the user is told that there is none.
 */
class JoinByShownCode(
    database: QorvelDatabase,
    household: HouseholdVault,
    clock: Clock,
    private val ioContext: CoroutineContext,
    private val network: LocalNetwork?,
    private val storageAt: (origin: String) -> GuestStorage,
    private val time: TimeSource = TimeSource.Monotonic,
    private val searching: Duration = 20.seconds,
) {
    private val joining = JoinByPairing(database, household, clock, ioContext)

    /** A code that was never shown, for keys that nobody ever saw. [isInPlace] as in [JoinByWords.read], and [by] as in [JoinableVault.join]. */
    suspend fun show(description: DeviceDescription, isInPlace: Boolean = false, by: List<PinPass> = emptyList()): CodeToShow {
        var made: ShownCode? = null
        try {
            return withContext(ioContext) {
                Libsodium.load()
                val presented = joining.present(description, isInPlace, isAnew = true, by = by)
                    ?: return@withContext CodeToShow.Refused(joining.whyNotPresented(isInPlace, by))
                CodeToShow.Shown(codeOf(presented).also { made = it })
            }
        } catch (e: CancellationException) {
            // Whoever left meanwhile does not get it, and nobody else would close it.
            made?.giveUp()
            throw e
        }
    }

    private suspend fun codeOf(presented: PresentedDevice): ShownCode {
        var port: LocalPort? = null
        try {
            port = listen()
            val shown = ShownCodeOfGuest(presented.device, port?.let { LanPlace(it.address, it.port) })
            return ShownCode(joining, presented, shown, port, storageAt, ioContext, time, searching)
        } catch (e: Exception) {
            port?.close()
            joining.forget(presented)
            throw e
        }
    }

    /** Null as well for a place that no QR code may say, and when the network fails: the address is typed then. */
    private suspend fun listen(): LocalPort? {
        val port = try {
            network?.listen()
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
        if (port == null) return null
        if (port.port in LanPlace.PORTS && isAddressAtHome(port.address)) return port
        port.close()
        return null
    }
}

/**
 * One QR code on the screen of this device, to be given up ([giveUp]) once it is shown no more. It is good for five minutes and for one attempt: as long as none [isAnswered], the user may type the address of the storage and go back to it. [listen], [keep] and
 * [meetAt] are never called together.
 */
class ShownCode internal constructor(
    private val joining: JoinByPairing,
    private val presented: PresentedDevice,
    private val shown: ShownCodeOfGuest,
    private val port: LocalPort?,
    private val storageAt: (origin: String) -> GuestStorage,
    private val ioContext: CoroutineContext,
    time: TimeSource,
    private val searching: Duration,
    private val hearing: (message: ByteArray) -> PairingGuest = shown::heard,
) : AutoCloseable {
    /** The text of the QR code, which holds a secret: for the screen alone, never for a journal. */
    val qrCode: String = shown.link
    private val end: TimeMark = time.markNow() + JoinByShortCode.MAILBOX_LIFE

    /** The other device opens a mailbox as it shows the address to type. */
    private val endOnceTyped: TimeMark = end + JoinByShortCode.MAILBOX_LIFE
    private val answered = MutableStateFlow(false)

    /** Whether another device read it, and an attempt is under way: only that one uses it from then on. */
    val isAnswered: StateFlow<Boolean> = answered.asStateFlow()

    @Volatile
    private var isClosed = false

    /** Those that were looked at and lead nowhere: they never will. */
    private val deadEnds = HashSet<Identifier>()

    /** Waits for the device that reads it to say where the storage is, over the local network. */
    suspend fun listen(): ShownReading = reading {
        if (isClosed) return@reading ShownReading.Used
        var heard: Heard? = null
        try {
            withTimeoutOrNull(end.left()) { heard = hear() }
            val came = heard
            if (came == null) {
                over(ShownReading.Expired)
            } else {
                heard = null
                attempt(came.guest, came.storage)
            }
        } finally {
            heard?.guest?.close()
        }
    }

    /** While the user types the address, nothing that comes is read: this one is over once it returns. */
    suspend fun keep() {
        delay(endOnceTyped.left())
        over(ShownReading.Expired)
    }

    /** By the storage at [origin], which the user typed. It throws what the storage throws as long as nothing was left there: the code is good still. */
    suspend fun meetAt(origin: String): ShownReading = reading {
        if (isClosed) return@reading ShownReading.Used
        if (!isStorageOrigin(origin)) return@reading ShownReading.UnusableOrigin
        val storage = storageAt(origin)
        val guest = shown.typed(StorageOrigin(origin))
        var isTaken = false
        try {
            when (firstSlotOf(guest, storage)) {
                null -> over(ShownReading.Expired)
                FirstSlot.NO_MAILBOX -> ShownReading.NobodyThere
                FirstSlot.FILLED -> over(ShownReading.SomebodyElse)
                FirstSlot.EMPTY -> {
                    isTaken = true
                    attempt(guest, storage)
                }
            }
        } finally {
            if (!isTaken) guest.close()
        }
    }

    /** What [way] leads to. Whoever left meanwhile does not get it: the device that answered is told so, for nobody else would close its mailbox. */
    private suspend fun reading(way: suspend () -> ShownReading): ShownReading {
        var led: ShownReading? = null
        try {
            return withContext(ioContext) { way().also { led = it } }
        } catch (e: CancellationException) {
            (led as? ShownReading.Met)?.device?.refuse()
            throw e
        }
    }

    /**
     * The other device opens its mailbox before it shows the address, but the user may have it from elsewhere: it is waited for a little. [FirstSlot.NO_MAILBOX] once that is over, null
     * once this code is.
     */
    private suspend fun firstSlotOf(guest: PairingGuest, storage: GuestStorage): FirstSlot? {
        var hasAnswered = false
        val slot = withTimeoutOrNull(minOf(endOnceTyped.left(), searching)) {
            var seen = storage.look("${guest.mailbox}")
            while (seen == FirstSlot.NO_MAILBOX) {
                hasAnswered = true
                delay(LOOKING_AGAIN)
                seen = storage.look("${guest.mailbox}")
            }
            seen
        }
        return when {
            slot != null -> slot
            endOnceTyped.hasPassedNow() -> null
            hasAnswered -> FirstSlot.NO_MAILBOX
            else -> throw NoAnswerInTimeException()
        }
    }

    private class NoAnswerInTimeException : Exception("the storage did not answer in time")

    private class Heard(val guest: PairingGuest, val storage: GuestStorage)

    /** The first message that leads to a mailbox where nobody was. What does not is dropped, and says nothing to whoever sent it. */
    private suspend fun hear(): Heard {
        if (port == null) awaitCancellation()
        var looked = 0
        var since = TimeSource.Monotonic.markNow()
        while (true) {
            // What comes without end leaves no other moment to stop.
            currentCoroutineContext().ensureActive()
            val message = port.receive()
            if (since.elapsedNow() >= 1.seconds) {
                since = TimeSource.Monotonic.markNow()
                looked = 0
            }
            if (!isAddressAtHome(message.from) || ++looked > IN_A_SECOND) continue
            val guest = try {
                hearing(message.bytes)
            } catch (_: RefusedBytesException) {
                continue
            }
            var isKept = false
            try {
                val storage = if (guest.mailbox in deadEnds) null else storageAt(checkNotNull(guest.origin).value)
                if (storage != null && isFree(guest, storage)) return Heard(guest, storage).also { isKept = true }
            } finally {
                if (!isKept) guest.close()
            }
        }
    }

    private suspend fun isFree(guest: PairingGuest, storage: GuestStorage): Boolean {
        val slot = try {
            withTimeoutOrNull(LOOKING) { storage.look("${guest.mailbox}") }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            // The other device says it again: it may answer then.
            null
        }
        if (slot == FirstSlot.FILLED || slot == FirstSlot.NO_MAILBOX) deadEnds += guest.mailbox
        return slot == FirstSlot.EMPTY
    }

    /** From here on this code is used up, whatever comes of it: [guest] has what it takes, until its end. */
    private suspend fun attempt(guest: PairingGuest, storage: GuestStorage): ShownReading {
        answered.value = true
        close()
        return try {
            when (val reading = joining.meet(guest, presented, checkNotNull(guest.origin), storage)) {
                is CodeReading.Met -> ShownReading.Met(reading.device)
                else -> ShownReading.Used
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            // Its first message may be there.
            ShownReading.Used
        }
    }

    private suspend fun over(reading: ShownReading): ShownReading {
        giveUp()
        return reading
    }

    /** It is shown no more: it is closed, and the keys that were drawn for it are kept no longer, unless an attempt is under way, which sees to them. Whoever waits by it is to be cancelled first. */
    suspend fun giveUp() {
        close()
        if (!answered.value) joining.forget(presented)
    }

    /** What it holds is wiped. An attempt under way goes on: it ends with whoever waits for it. */
    override fun close() {
        isClosed = true
        shown.close()
        port?.close()
    }

    override fun toString(): String = "ShownCode(hidden)"

    private companion object {
        /** What is looked at of what comes, at most: nobody can have this device compute without end. */
        const val IN_A_SECOND = 20
        val LOOKING_AGAIN = 5.seconds
        val LOOKING = 10.seconds
    }
}
