package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.DevicesAtStake
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.core.sync.TakeBackOutcome
import io.github.zimbrel.qorvel.core.sync.TakeBackReading
import io.github.zimbrel.qorvel.core.vault.AnsweredCode
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.DeviceInvitation
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.InvitedDevice
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.core.vault.PairingUnderWayException
import io.github.zimbrel.qorvel.core.vault.PinNeededToInviteException
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.QrReading
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.WrongQr
import io.github.zimbrel.qorvel.core.vault.guestsOf
import java.io.IOException
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeout

/** A household that no storage knows. Its codes open nothing. */
internal class FakeHouseholdDevices(vararg members: VaultMember = arrayOf(TV, PHONE, KITCHEN)) : HouseholdDevices {
    override val shown = MutableStateFlow(DevicesShown(members.toList(), origin = "https://coffre.example.org"))
    val removals = mutableListOf<String>()
    val allowed = mutableListOf<KeyringIssue>()

    /** Holds back what the storage is asked for. */
    var gate: CompletableDeferred<Unit>? = null
    var reading: TakeBackReading = TakeBackReading.Found(
        DevicesAtStake("v1", listOf(VaultDevice("b2", "Téléphone", "Android"), VaultDevice("c3", "Cuisine", "Fire TV")), DevicesFrom.STORAGE),
    )
    /** Every request takes too long. */
    var isTooSlow = false

    /** Holds back what the words sign. */
    var signing: CompletableDeferred<Unit>? = null
    var outcome: TakeBackOutcome? = TakeBackOutcome.Taken
    var confirmed: Confirmed = emptyMap()
        private set
    private var formerChoice: PlacesChosen? = null
    val takenBack = mutableListOf<Pair<String, Set<String>>>()

    override suspend fun remove(device: String) {
        removals += device
        takenOut += device to emptySet()
        change { copy(leaving = leaving + device) }
    }

    /** What a device keeps, whatever shows it. */
    private var takenOut = emptyMap<String, Set<String>>()

    private fun change(change: DevicesShown.() -> DevicesShown) {
        shown.value = shown.value.change().run { copy(guests = members.guestsOf(takenOut, leaving), hosts = hosts.filterNot { it.id in leaving }) }
    }

    override suspend fun keepGuests(devices: Set<String>) {
        takenOut = takenOut.mapValues { (_, kept) -> kept + devices }
        change { this }
    }

    override suspend fun keepHost(host: String) {
        shown.value = shown.value.run { copy(hosts = hosts.filterNot { it.id == host }) }
    }

    /** The storage took it. */
    fun settle() {
        change { copy(members = members.map { if (it.id in leaving) it.copy(isActive = false) else it }, leaving = emptySet()) }
    }

    override suspend fun allow(issue: KeyringIssue, by: List<PinPass>) {
        givenBy += by
        if (isPinNeeded && by.isEmpty()) throw PinNeededToInviteException()
        allowed += issue
    }

    override suspend fun lookBeforeTakingBack(words: String): TakeBackReading {
        gate?.await()
        if (isTooSlow) withTimeout(1) { awaitCancellation() }
        return (reading as? TakeBackReading.Found)?.let { TakeBackReading.Found(it.devices, formerChoice) } ?: reading
    }

    override suspend fun takeBack(words: String, seen: DevicesAtStake, without: Set<String>, confirmed: Confirmed, along: Set<String>): TakeBackOutcome {
        takenBack += words to without
        formerChoice = PlacesChosen(seen.vault, seen.devices.mapTo(HashSet()) { it.id }, without, confirmed, along)
        this.confirmed = confirmed
        signing?.await()
        return outcome ?: throw IOException("fictive")
    }

    fun forget() {
        formerChoice = null
    }

    /** The other device answers to the code. */
    var coming = CompletableDeferred<InvitationReading>()
    var isUnreachable = false
    var isUnderWay = false

    /** For how long the storage is to be left alone. */
    var wait: Duration? = null
    val invitations = mutableListOf<Boolean>()

    /** How many codes were left on the storage. */
    var open = 0

    /** The PINs that came with each way to add a device or to let one back in, and whether one is needed. */
    val givenBy = mutableListOf<List<PinPass>>()
    var isPinNeeded = false

    override suspend fun invite(isTyped: Boolean, by: List<PinPass>): DeviceInvitation {
        givenBy += by
        if (isPinNeeded && by.isEmpty()) throw PinNeededToInviteException()
        gate?.await()
        wait?.let { throw StorageException(retryAfter = it) }
        if (isUnreachable) throw IOException("fictive")
        if (isUnderWay) throw PairingUnderWayException()
        invitations += isTyped
        open++
        return object : DeviceInvitation {
            override val qrCode = QR.takeUnless { isTyped }
            override val shortCode = "K7MP2 QX4Z9".takeIf { isTyped }

            override suspend fun meet(): InvitationReading {
                var isMet = false
                try {
                    return coming.await().also { isMet = it is InvitationReading.Met }
                } finally {
                    if (!isMet) open--
                }
            }
        }
    }

    /** What was read of the QR code of the other device, and why each of them is not one, before one is. */
    val scanned = mutableListOf<String>()
    var wrongCodes = listOf<WrongQr>()

    /** The address of the storage, once the user is to type it on the other device. */
    val address = MutableStateFlow<String?>(null)

    override suspend fun answer(qrCode: String, by: List<PinPass>): QrReading {
        givenBy += by
        if (isPinNeeded && by.isEmpty()) throw PinNeededToInviteException()
        gate?.await()
        scanned += qrCode
        wrongCodes.getOrNull(scanned.size - 1)?.let { return QrReading.Wrong(it) }
        return QrReading.Read(object : AnsweredCode {
            override val address = this@FakeHouseholdDevices.address

            override fun showAddress() {
                this@FakeHouseholdDevices.address.value = shown.value.origin
            }

            override suspend fun meet(): InvitationReading {
                if (isUnreachable) throw IOException("fictive")
                if (isUnderWay) throw PairingUnderWayException()
                open++
                var isMet = false
                try {
                    return coming.await().also { isMet = it is InvitationReading.Met }
                } finally {
                    if (!isMet) open--
                }
            }
        })
    }

    inner class Guest(override val name: String = "Chambre", private vararg val outcomes: LetInOutcome = arrayOf(LetInOutcome.ADMITTED)) : InvitedDevice {
        override val id = "d4"
        override val code = "042917"

        /** The mailbox is gone. */
        val end = CompletableDeferred<Unit>()
        var asked = 0
            private set
        var isRefused = false
            private set

        override suspend fun awaitEnd() = end.await()

        override suspend fun letIn(): LetInOutcome {
            gate?.await()
            val outcome = outcomes[asked.coerceAtMost(outcomes.lastIndex)]
            asked++
            if (outcome == LetInOutcome.ADMITTED || outcome == LetInOutcome.ADMITTED_WITHOUT_TOKEN) {
                shown.value = shown.value.run { copy(members = members + VaultMember(id, name, "Android TV", isActive = true, isThisOne = false, addedBy = "a1")) }
            }
            return outcome
        }

        override suspend fun refuse() {
            isRefused = true
        }
    }

    companion object {
        val TV = VaultMember("a1", "Salon", "Android TV", isActive = true, isThisOne = true, addedBy = null)
        val PHONE = VaultMember("b2", "Téléphone", "Android", isActive = true, isThisOne = false, addedBy = "a1")
        val KITCHEN = VaultMember("c3", "Cuisine", "Fire TV", isActive = true, isThisOne = false, addedBy = "b2")
        const val QR = "https://qorvel.app/lier/#1.9y1kqk0mXx0f3kq9Y3Zr4AAbbCCddEEffGGhhIIjjKKll.coffre.example.org.fictive-fictive-fictive-fictive"
    }
}
