package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.DevicesAtStake
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.vault.AnsweredCode
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.DeviceInvitation
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.InvitedDevice
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.core.vault.QrReading
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** Those that [made] gives, once one is asked for something. */
class LateDevices(private val made: suspend () -> HouseholdDevices) : HouseholdDevices {
    override val shown: Flow<DevicesShown> = flow { emitAll(made().shown) }

    override suspend fun remove(device: String) = made().remove(device)

    override suspend fun keepGuests(devices: Set<String>) = made().keepGuests(devices)

    override suspend fun keepHost(host: String) = made().keepHost(host)

    override suspend fun allow(issue: KeyringIssue, by: List<PinPass>) = made().allow(issue, by)

    override suspend fun lookBeforeTakingBack(words: String) = made().lookBeforeTakingBack(words)

    override suspend fun takeBack(words: String, seen: DevicesAtStake, without: Set<String>, confirmed: Confirmed, along: Set<String>) = made().takeBack(words, seen, without, confirmed, along)

    override suspend fun invite(isTyped: Boolean, by: List<PinPass>) = made().invite(isTyped, by)

    override suspend fun answer(qrCode: String, by: List<PinPass>) = made().answer(qrCode, by)
}

/** These devices, to which another one is added, or let back in, with the PINs that [given] tells were given by then. */
fun HouseholdDevices.givenBy(given: () -> List<PinPass>): HouseholdDevices = DevicesGivenBy(this, given)

private class DevicesGivenBy(private val devices: HouseholdDevices, private val given: () -> List<PinPass>) : HouseholdDevices by devices {
    override suspend fun allow(issue: KeyringIssue, by: List<PinPass>) = devices.allow(issue, by + given())

    override suspend fun invite(isTyped: Boolean, by: List<PinPass>) = devices.invite(isTyped, by + given())

    override suspend fun answer(qrCode: String, by: List<PinPass>) = devices.answer(qrCode, by + given())
}

/** These devices, none of which is changed, nor another one added, once whoever asks may not: [isOpen]. */
fun HouseholdDevices.guarded(isOpen: suspend () -> Boolean): HouseholdDevices = GuardedDevices(this, isOpen)

private class GuardedDevices(private val devices: HouseholdDevices, private val isOpen: suspend () -> Boolean) : HouseholdDevices by devices {
    private suspend fun check() = check(isOpen()) { "not for this profile" }

    override suspend fun remove(device: String) {
        check()
        devices.remove(device)
    }

    override suspend fun keepGuests(devices: Set<String>) {
        check()
        this.devices.keepGuests(devices)
    }

    override suspend fun keepHost(host: String) {
        check()
        devices.keepHost(host)
    }

    override suspend fun allow(issue: KeyringIssue, by: List<PinPass>) {
        check()
        devices.allow(issue, by)
    }

    override suspend fun lookBeforeTakingBack(words: String) = check().let { devices.lookBeforeTakingBack(words) }

    override suspend fun takeBack(words: String, seen: DevicesAtStake, without: Set<String>, confirmed: Confirmed, along: Set<String>) =
        check().let { devices.takeBack(words, seen, without, confirmed, along) }

    override suspend fun invite(isTyped: Boolean, by: List<PinPass>): DeviceInvitation {
        check()
        val invitation = devices.invite(isTyped, by)
        return object : DeviceInvitation by invitation {
            override suspend fun meet() = invitation.meet().guarded()
        }
    }

    override suspend fun answer(qrCode: String, by: List<PinPass>): QrReading {
        check()
        val reading = devices.answer(qrCode, by)
        if (reading !is QrReading.Read) return reading
        val code = reading.code
        return QrReading.Read(object : AnsweredCode by code {
            override suspend fun meet() = code.meet().guarded()
        })
    }

    private fun InvitationReading.guarded() = if (this is InvitationReading.Met) InvitationReading.Met(GuardedGuest(device, isOpen)) else this
}

/** The one that came, of which a yes adds nothing once whoever says it may not. */
private class GuardedGuest(private val device: InvitedDevice, private val isOpen: suspend () -> Boolean) : InvitedDevice by device {
    override suspend fun letIn(): LetInOutcome {
        if (isOpen()) return device.letIn()
        device.refuse()
        return LetInOutcome.OVER
    }
}
