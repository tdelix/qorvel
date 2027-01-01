package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.PinNeededToInviteException
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_issue_returned_pin_needed
import io.github.zimbrel.qorvel.resources.vault_issue_returned_pin_right
import kotlinx.coroutines.CoroutineScope

/** What the screen of the devices is at. */
sealed interface DevicesPage {
    data object List : DevicesPage

    /** What is to be known of this device: it does not take itself out. */
    data object Own : DevicesPage

    /** Without a storage, nobody is taken out, and nobody [comes in][isToAdd]. */
    data class NoStorage(val isToAdd: Boolean) : DevicesPage

    /** Whether [device] is to lose its place. */
    data class Removing(val device: VaultMember) : DevicesPage

    data object TakingBack : DevicesPage

    data object Adding : DevicesPage
}

/** The PIN asked for before a device that was taken out is let back in was right: the user says yes again. */
val PIN_RIGHT = Said(Res.string.vault_issue_returned_pin_right, isFault = false)

/** The way through the devices of the vault: who is there, who comes and who leaves, and what the user settles when the vault went on without this device. What comes of it goes to [untold]. */
@Stable
class DevicesFlow(scope: CoroutineScope, private val devices: HouseholdDevices, val untold: Untold) {
    val work = BackupWork(scope)
    val takeBack = TakeBackFlow(scope, devices) { said ->
        untold.said = said
        page = DevicesPage.List
    }
    val add = AddDeviceFlow(scope, devices) { said ->
        untold.said = said
        last = null
        page = DevicesPage.List
    }
    var page: DevicesPage by mutableStateOf(DevicesPage.List)
        private set

    /** The device that was looked at last, for the remote to come back to it. */
    var last: String? = null
        private set

    /** Those that lost their place while this was open. */
    var removed: List<VaultMember> by mutableStateOf(emptyList())
        private set

    /** Those that are to leave, until they are seen gone. */
    private var leaving: Set<String> = emptySet()

    /** The return of a device that the user said no to. It is asked again the next time: nothing else can be done of it. */
    var isRefused: KeyringIssue? by mutableStateOf(null)
        private set

    fun note(shown: DevicesShown) {
        if (shown.issue?.kind != KeyringIssue.Kind.RETURNED) hushPin()
        val gone = shown.members.filter { !it.isActive && it.id in leaving }
        if (gone.isNotEmpty()) removed = removed + gone
        leaving = leaving + shown.leaving - gone.mapTo(HashSet()) { it.id }
    }

    /** The user looked at [guests], and keeps them. */
    fun keep(guests: List<VaultMember>) {
        if (work.isBusy) return
        // The remote goes to the first thing to choose, as what it was on is gone.
        last = null
        untold.said = emptyList()
        work.start {
            devices.keepGuests(guests.mapTo(HashSet()) { it.id })
            removed = emptyList()
            emptyList()
        }
    }

    /** The user keeps [host], which let this device in. */
    fun keepHost(host: VaultMember) {
        if (work.isBusy) return
        last = null
        hush()
        work.start {
            devices.keepHost(host.id)
            emptyList()
        }
    }

    fun look(device: VaultMember, hasStorage: Boolean) {
        last = device.id
        hush()
        page = when {
            device.isThisOne -> DevicesPage.Own
            hasStorage -> DevicesPage.Removing(device)
            else -> DevicesPage.NoStorage(isToAdd = false)
        }
    }

    fun remove(device: VaultMember) {
        if (work.isBusy) return
        // It may be gone before the list says that it leaves.
        leaving = leaving + device.id
        page = DevicesPage.List
        work.start {
            devices.remove(device.id)
            emptyList()
        }
    }

    fun letBackIn(issue: KeyringIssue) {
        untold.said = emptyList()
        work.start {
            try {
                devices.allow(issue)
                emptyList()
            } catch (_: PinNeededToInviteException) {
                listOf(Said(Res.string.vault_issue_returned_pin_needed))
            }
        }
    }

    /** The user goes on: what was told is known. */
    private fun hush() {
        work.said = emptyList()
        untold.said = emptyList()
    }

    /** There is nothing left to say yes to, or it takes another PIN. */
    private fun hushPin() {
        untold.said = untold.said - PIN_RIGHT
    }

    fun refuseBack(issue: KeyringIssue) {
        hushPin()
        isRefused = issue
    }

    fun startTakingBack() {
        hush()
        page = DevicesPage.TakingBack
    }

    fun startAdding(hasStorage: Boolean) {
        last = null
        hush()
        add.restart()
        page = if (hasStorage) DevicesPage.Adding else DevicesPage.NoStorage(isToAdd = true)
    }

    /** From the device that was added to the list. */
    fun leaveAdding() {
        add.restart()
        page = DevicesPage.List
    }

    /** One step back; false when there is none here. */
    fun back(): Boolean {
        when (page) {
            DevicesPage.List -> return false.also { hush() }
            DevicesPage.TakingBack -> if (!takeBack.back()) page = DevicesPage.List
            DevicesPage.Adding -> if (!add.back()) leaveAdding()
            else -> page = DevicesPage.List
        }
        return true
    }

    /** Whoever comes back to the app may be somebody else, who is not to say yes to what was asked of the one before. What was typed is not looked at here. */
    fun forgetQuestion() {
        hushPin()
        if (page is DevicesPage.Removing) page = DevicesPage.List
    }

    /** The same, and nothing that was typed is there any more. */
    fun forget() {
        forgetQuestion()
        when (page) {
            DevicesPage.TakingBack -> takeBack.forget()
            DevicesPage.Adding -> add.forget()
            else -> Unit
        }
    }

    fun close() {
        takeBack.close()
        add.close()
    }
}
