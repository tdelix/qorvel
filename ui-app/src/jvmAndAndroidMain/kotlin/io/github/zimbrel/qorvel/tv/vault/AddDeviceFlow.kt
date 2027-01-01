package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.core.vault.AnsweredCode
import io.github.zimbrel.qorvel.core.vault.DeviceInvitation
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.InvitedDevice
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.core.vault.MOST_DEVICES
import io.github.zimbrel.qorvel.core.vault.PairingUnderWayException
import io.github.zimbrel.qorvel.core.vault.PinNeededToInviteException
import io.github.zimbrel.qorvel.core.vault.QrReading
import io.github.zimbrel.qorvel.core.vault.WrongQr
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_add_differs
import io.github.zimbrel.qorvel.resources.vault_add_done
import io.github.zimbrel.qorvel.resources.vault_add_doubt
import io.github.zimbrel.qorvel.resources.vault_add_forgotten
import io.github.zimbrel.qorvel.resources.vault_add_full
import io.github.zimbrel.qorvel.resources.vault_add_half
import io.github.zimbrel.qorvel.resources.vault_add_known
import io.github.zimbrel.qorvel.resources.vault_add_over
import io.github.zimbrel.qorvel.resources.vault_add_pin_needed
import io.github.zimbrel.qorvel.resources.vault_add_say_yes
import io.github.zimbrel.qorvel.resources.vault_add_spoiled
import io.github.zimbrel.qorvel.resources.vault_add_under_way
import io.github.zimbrel.qorvel.resources.vault_backup_failed
import io.github.zimbrel.qorvel.resources.vault_backup_no_vault
import io.github.zimbrel.qorvel.resources.vault_scan_used
import io.github.zimbrel.qorvel.resources.vault_storage_behind
import io.github.zimbrel.qorvel.resources.vault_storage_no_answer
import io.github.zimbrel.qorvel.resources.vault_storage_wait
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource

/** Nothing stops the exchange: who is there can be changed. */
val DevicesShown.isSettled: Boolean get() = members.isNotEmpty() && issue == null && !isRefused

/** Nothing is to be settled before another device comes in through the storage. */
val DevicesShown.canAdd: Boolean get() = origin != null && isSettled && hosts.isEmpty()

/** What the user sees of a device that is being added. */
sealed interface AddStep {
    /** By a QR code, or by a code to type. */
    data object Ask : AddStep

    data object Busy : AddStep

    class Showing(val invitation: DeviceInvitation) : AddStep

    /** The camera looks for the QR code that the other device shows. */
    @Stable
    class Scanning : AddStep {
        /** Why what it read last is not that one. */
        var wrong: WrongQr? by mutableStateOf(null)
            internal set
    }

    /** The [code] of the other device was read, and that one is told where to answer. */
    class Answering(val code: AnsweredCode) : AddStep

    /** [device] came, and both show a code: [why] the yes that was given led to nothing yet. */
    class Comparing(val device: InvitedDevice, val why: StringResource? = null) : AddStep

    /** It is over. [added] is the device that has its place since; it [is to go][isHalf] when it cannot use it. */
    class Over(val said: List<Said>, val added: String? = null, val isHalf: Boolean = false, val canBeginAgain: Boolean = added == null) : AddStep
}

/**
 * A device added to the vault from this one: a code to show, then the yes of the user, without which nothing is added. [onLeft] gets what is to be told
 * once the app was left on the way: whoever comes back starts again from the list, and from its PIN.
 */
@Stable
class AddDeviceFlow(private val scope: CoroutineScope, private val devices: HouseholdDevices, private val onLeft: (List<Said>) -> Unit) {
    var step: AddStep by mutableStateOf(AddStep.Ask)
        private set

    private enum class Way { TYPED, SHOWN, SCANNED }

    private var way = Way.SHOWN

    /** Whether the last way was the QR code of the other device. */
    val isScanned: Boolean get() = way == Way.SCANNED

    /** The wait for the other device, then for what may take the question back. */
    private var waiting: Job? = null

    /** A yes was given and its answer did not come: the device may be in the vault. */
    private var isInDoubt = false

    /** The app was left while a yes was on its way. */
    private var isLeft = false

    fun restart() {
        stop()
        step = AddStep.Ask
    }

    /** Shows a code: one to type when [isTyped], or else a QR code. */
    fun show(isTyped: Boolean) {
        if (step is AddStep.Busy) return
        stop()
        way = if (isTyped) Way.TYPED else Way.SHOWN
        step = AddStep.Busy
        meet {
            val invitation = devices.invite(isTyped)
            step = AddStep.Showing(invitation)
            invitation.meet()
        }
    }

    /** Looks for the QR code that the other device shows. */
    fun scan() {
        if (step is AddStep.Busy) return
        stop()
        way = Way.SCANNED
        step = AddStep.Scanning()
    }

    /** The camera read [qrCode]: it goes on looking unless that is the code of a device to add. False when it is not looked at now, and is to be read again. */
    fun read(qrCode: String): Boolean {
        val scanning = step as? AddStep.Scanning ?: return false
        if (waiting?.isActive == true) return false
        meet {
            when (val reading = devices.answer(qrCode)) {
                is QrReading.Wrong -> null.also { scanning.wrong = reading.why }
                is QrReading.Read -> {
                    step = AddStep.Answering(reading.code)
                    reading.code.meet()
                }
            }
        }
        return true
    }

    /** By the same way as the last time. */
    fun again() = if (isScanned) scan() else show(isTyped = way == Way.TYPED)

    private class Asked(val reading: InvitationReading?)

    /** Goes on with the device that [ask] waits for, or says why none came; it gives null when there is nothing to say. */
    private fun meet(ask: suspend () -> InvitationReading?) {
        waiting = scope.launch {
            var wait: Duration? = null
            try {
                val asked = asking { telling({ wait = it }) { Asked(ask()) } }
                step = when (val met = if (asked == null) null else asked.reading ?: return@launch) {
                    is InvitationReading.Met -> return@launch compare(met.device)
                    InvitationReading.Over -> over(Res.string.vault_add_over)
                    InvitationReading.Spoiled -> over(Res.string.vault_add_spoiled)
                    InvitationReading.Known -> over(Res.string.vault_add_known)
                    InvitationReading.CodeUsed -> over(Res.string.vault_scan_used)
                    null -> AddStep.Over(listOfNotNull(Said(Res.string.vault_storage_no_answer), wait?.let { Said(Res.string.vault_storage_wait, "${(it + 1.minutes - 1.milliseconds).inWholeMinutes}") }))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: PairingUnderWayException) {
                step = over(Res.string.vault_add_under_way)
            } catch (_: PinNeededToInviteException) {
                step = pinNeeded()
            } catch (_: Exception) {
                step = over(Res.string.vault_backup_failed)
            }
        }
    }

    /** [onWait] gets for how long nothing more can be asked, when the storage is to be left alone. */
    private suspend fun <T> telling(onWait: (Duration?) -> Unit, ask: suspend () -> T): T = try {
        ask()
    } catch (e: StorageException) {
        onWait(e.retryAfter)
        throw e
    }

    /** The question is taken back once a yes would lead nowhere. */
    private suspend fun compare(device: InvitedDevice) {
        step = AddStep.Comparing(device)
        device.awaitEnd()
        step = over(Res.string.vault_add_over)
    }

    /** Both devices show the same code. After a failure of the network, it can be said again. */
    fun agree() {
        val device = (step as? AddStep.Comparing)?.device ?: return
        // What comes of it says whether the other device is there still.
        waiting?.cancel()
        step = AddStep.Busy
        isInDoubt = true
        scope.launch {
            val outcome = withContext(NonCancellable) { device.letIn() }
            isInDoubt = outcome == LetInOutcome.UNANSWERED || outcome == LetInOutcome.CHANGED
            val next = when (outcome) {
                LetInOutcome.ADMITTED -> AddStep.Over(listOfNotNull(Said(Res.string.vault_add_done, device.name, isFault = false), Said(Res.string.vault_add_say_yes, isFault = false).takeIf { way != Way.SHOWN }), device.id)
                LetInOutcome.ADMITTED_WITHOUT_TOKEN -> AddStep.Over(listOf(Said(Res.string.vault_add_half, device.name)), device.id, isHalf = true)
                LetInOutcome.OVER -> over(Res.string.vault_add_over)
                LetInOutcome.KNOWN -> over(Res.string.vault_add_known)
                LetInOutcome.FULL -> AddStep.Over(listOf(Said(Res.string.vault_add_full, "$MOST_DEVICES")), canBeginAgain = false)
                LetInOutcome.KEYRING_BEHIND -> AddStep.Over(listOf(Said(Res.string.vault_storage_behind)), canBeginAgain = false)
                LetInOutcome.PIN_NEEDED -> pinNeeded()
                LetInOutcome.NO_VAULT -> AddStep.Over(listOf(Said(Res.string.vault_backup_no_vault)), canBeginAgain = false)
                LetInOutcome.UNANSWERED -> AddStep.Comparing(device, Res.string.vault_storage_no_answer)
                LetInOutcome.CHANGED -> AddStep.Comparing(device, Res.string.vault_backup_failed)
            }
            when {
                !isLeft -> goOn(next)
                next is AddStep.Over -> leave(next.said)
                // Who is there now may not have seen what the other device shows.
                else -> {
                    refuse(device)
                    leave(doubtOf(device).said)
                }
            }
        }
    }

    /** One more yes can be given to a device as long as it is there. */
    private fun goOn(next: AddStep) {
        step = next
        val device = (next as? AddStep.Comparing)?.device ?: return
        waiting = scope.launch {
            device.awaitEnd()
            step = doubtOf(device)
            refuse(device)
        }
    }

    fun disagree() {
        val device = (step as? AddStep.Comparing)?.device ?: return
        step = if (isInDoubt) doubtOf(device) else over(Res.string.vault_add_differs)
        refuse(device)
    }

    /** One step back; false when there is none here. A yes that was given goes to its end. */
    fun back(): Boolean {
        val at = step
        when {
            at is AddStep.Ask || at is AddStep.Over -> return false
            at is AddStep.Comparing -> disagree()
            !isInDoubt -> restart()
        }
        return true
    }

    /** Whoever comes back to the app may be somebody else, and the storage is not asked for anything meanwhile. */
    fun forget() {
        val at = step
        // A yes that was given goes to its end: what comes of it is told then.
        if (at is AddStep.Busy && isInDoubt) {
            isLeft = true
            return
        }
        val said = when {
            at is AddStep.Ask || at is AddStep.Scanning -> emptyList()
            at is AddStep.Over -> at.said
            at is AddStep.Comparing && isInDoubt -> doubtOf(at.device).said
            else -> over(Res.string.vault_add_forgotten).said
        }
        stop()
        leave(said)
    }

    private fun leave(said: List<Said>) {
        isLeft = false
        step = AddStep.Ask
        onLeft(said)
    }

    /** A yes that was given goes to its end without the screen: what comes of it is told to whoever opens it next. */
    fun close() {
        if (step is AddStep.Busy && isInDoubt) isLeft = true else stop()
    }

    private fun stop() {
        waiting?.cancel()
        (step as? AddStep.Comparing)?.let { refuse(it.device) }
        isInDoubt = false
    }

    /** Begun at once, for the screen may be going, and its scope with it. */
    private fun refuse(device: InvitedDevice) {
        waiting?.cancel()
        isInDoubt = false
        scope.launch(start = CoroutineStart.UNDISPATCHED) { device.refuse() }
    }

    private fun doubtOf(device: InvitedDevice) = AddStep.Over(listOf(Said(Res.string.vault_add_doubt, device.name)), canBeginAgain = false)

    /** It is asked for on the way here: beginning again from this step would lead to the same. */
    private fun pinNeeded() = AddStep.Over(listOf(Said(Res.string.vault_add_pin_needed)), canBeginAgain = false)

    private fun over(why: StringResource) = AddStep.Over(listOf(Said(why)))
}
