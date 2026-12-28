package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.PairingUnderWayException
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.letInBy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** What the screen of the devices is at. */
internal sealed interface DevicesPage {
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

/** The way through the devices of the vault: who is there, who comes and who leaves, and what the user settles when the vault went on without this device. */
@Stable
internal class DevicesFlow(scope: CoroutineScope, private val devices: HouseholdDevices) {
    val work = BackupWork(scope)
    val takeBack = TakeBackFlow(scope, devices) { said ->
        work.said = said
        page = DevicesPage.List
    }
    val add = AddDeviceFlow(scope, devices) { said ->
        work.said = said
        last = null
        page = DevicesPage.List
    }
    var page: DevicesPage by mutableStateOf(DevicesPage.List)
        private set

    /** The device that was looked at last, for the remote to come back to it. */
    var last: String? = null
        private set

    /** Those that lost their place while this was open, for the user to look at whom they had let in. */
    var removed: List<VaultMember> by mutableStateOf(emptyList())
        private set

    /** Those that are to leave, until they are seen gone. */
    private var leaving: Set<String> = emptySet()

    /** The return of a device that the user said no to. It is asked again the next time: nothing else can be done of it. */
    var isRefused: KeyringIssue? by mutableStateOf(null)
        private set

    /** What waits for the PIN of the profile in use. */
    var locked: (() -> Unit)? by mutableStateOf(null)
        private set
    private var isUnlocked = false

    fun note(shown: DevicesShown) {
        val gone = shown.members.filter { !it.isActive && it.id in leaving }
        if (gone.isNotEmpty()) removed = removed + gone
        leaving = leaving + shown.leaving - gone.mapTo(HashSet()) { it.id }
    }

    /** Those that came in by the ones that just left, and that have their place still. */
    fun letIn(shown: DevicesShown): List<VaultMember> = shown.members.letInBy(removed.mapTo(HashSet()) { it.id }).filterNot { it.isThisOne || it.id in shown.leaving }

    /** The user looked at them. */
    fun keepThem() {
        removed = emptyList()
        // The remote goes to the first thing to choose, as what it was on is gone.
        last = null
    }

    fun look(device: VaultMember, hasStorage: Boolean) {
        last = device.id
        work.said = emptyList()
        page = when {
            device.isThisOne -> DevicesPage.Own
            hasStorage -> DevicesPage.Removing(device)
            else -> DevicesPage.NoStorage(isToAdd = false)
        }
    }

    /** [act] once the PIN was typed, when there [is one][hasPin] to type. */
    fun unlocked(hasPin: Boolean, act: () -> Unit) {
        if (hasPin && !isUnlocked) locked = act else act()
    }

    fun unlock() {
        // The app may have been left while the PIN was looked at.
        val act = locked ?: return
        isUnlocked = true
        locked = null
        act()
    }

    fun leaveLocked() {
        locked = null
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

    fun letBackIn(issue: KeyringIssue) = devices.allow(issue)

    fun refuseBack(issue: KeyringIssue) {
        isRefused = issue
    }

    fun startTakingBack() {
        work.said = emptyList()
        page = DevicesPage.TakingBack
    }

    fun startAdding(hasStorage: Boolean) {
        last = null
        work.said = emptyList()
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
            DevicesPage.List -> return false
            DevicesPage.TakingBack -> if (!takeBack.back()) page = DevicesPage.List
            DevicesPage.Adding -> if (!add.back()) leaveAdding()
            else -> page = DevicesPage.List
        }
        return true
    }

    /** Whoever comes back to the app may be somebody else. */
    fun forget() {
        isUnlocked = false
        locked = null
        when (page) {
            is DevicesPage.Removing -> page = DevicesPage.List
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

/**
 * The profile whose PIN is asked before the devices of the vault are changed: the one [inUse], in a household that has a child. A child has no other way there. Null when nothing is asked.
 */
internal fun lockOfDevices(profiles: List<ViewerProfile>, inUse: ViewerProfile?): String? = inUse?.takeIf { it.hasPin && profiles.any(ViewerProfile::isChild) }?.id

/** What the storage gave, or null when it did not answer as it should. A defect of the app goes on its way, as does a code that has to wait for another one. */
internal suspend fun <T : Any> asking(act: suspend () -> T): T? = try {
    act()
} catch (_: CancellationException) {
    // A request that took too long is a failure like another.
    currentCoroutineContext().ensureActive()
    null
} catch (e: IllegalStateException) {
    throw e
} catch (e: PairingUnderWayException) {
    throw e
} catch (_: Exception) {
    null
}
