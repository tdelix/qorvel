package io.github.zimbrel.qorvel.tv.vault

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

    override suspend fun allow(issue: KeyringIssue) = made().allow(issue)

    override suspend fun lookBeforeTakingBack(words: String) = made().lookBeforeTakingBack(words)

    override suspend fun takeBack(words: String, seen: DevicesAtStake, without: Set<String>, confirmed: Confirmed, along: Set<String>) = made().takeBack(words, seen, without, confirmed, along)

    override suspend fun invite(isTyped: Boolean) = made().invite(isTyped)

    override suspend fun answer(qrCode: String) = made().answer(qrCode)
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

    override suspend fun allow(issue: KeyringIssue) {
        check()
        devices.allow(issue)
    }

    override suspend fun lookBeforeTakingBack(words: String) = check().let { devices.lookBeforeTakingBack(words) }

    override suspend fun takeBack(words: String, seen: DevicesAtStake, without: Set<String>, confirmed: Confirmed, along: Set<String>) =
        check().let { devices.takeBack(words, seen, without, confirmed, along) }

    override suspend fun invite(isTyped: Boolean): DeviceInvitation {
        check()
        val invitation = devices.invite(isTyped)
        return object : DeviceInvitation by invitation {
            override suspend fun meet() = invitation.meet().guarded()
        }
    }

    override suspend fun answer(qrCode: String): QrReading {
        check()
        val reading = devices.answer(qrCode)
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
