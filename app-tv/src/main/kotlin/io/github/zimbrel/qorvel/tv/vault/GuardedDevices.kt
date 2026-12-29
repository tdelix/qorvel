package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.sync.DevicesAtStake
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.DeviceInvitation
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.InvitedDevice
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.tv.Opening as LateOpening
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** Those that [made] gives, once one is asked for something. */
internal class LateDevices(private val made: LateOpening<HouseholdDevices>) : HouseholdDevices {
    override val shown: Flow<DevicesShown> = flow { emitAll(made.await().shown) }

    override suspend fun remove(device: String) = made.await().remove(device)

    override suspend fun keepGuests(devices: Set<String>) = made.await().keepGuests(devices)

    override suspend fun keepHost(host: String) = made.await().keepHost(host)

    override suspend fun allow(issue: KeyringIssue) = made.await().allow(issue)

    override suspend fun lookBeforeTakingBack(words: String) = made.await().lookBeforeTakingBack(words)

    override suspend fun takeBack(words: String, seen: DevicesAtStake, without: Set<String>, confirmed: Confirmed, along: Set<String>) = made.await().takeBack(words, seen, without, confirmed, along)

    override suspend fun invite(isTyped: Boolean) = made.await().invite(isTyped)
}

/** These devices, none of which is changed, nor another one added, once whoever asks may not: [isOpen]. */
internal fun HouseholdDevices.guarded(isOpen: suspend () -> Boolean): HouseholdDevices = GuardedDevices(this, isOpen)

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
            override suspend fun meet() = when (val met = invitation.meet()) {
                is InvitationReading.Met -> InvitationReading.Met(GuardedGuest(met.device, isOpen))
                else -> met
            }
        }
    }
}

/** The one that came, of which a yes adds nothing once whoever says it may not. */
private class GuardedGuest(private val device: InvitedDevice, private val isOpen: suspend () -> Boolean) : InvitedDevice by device {
    override suspend fun letIn(): LetInOutcome {
        if (isOpen()) return device.letIn()
        device.refuse()
        return LetInOutcome.OVER
    }
}
