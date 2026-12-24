package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.BackupFiles
import io.github.zimbrel.qorvel.core.backup.RestorableVault
import io.github.zimbrel.qorvel.core.backup.RestoreReading
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.backup.VaultRestore
import io.github.zimbrel.qorvel.core.backup.leavingUnlessKept
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.resources.vault_file_damaged
import io.github.zimbrel.qorvel.resources.vault_keys_not_kept
import io.github.zimbrel.qorvel.resources.vault_restore_has_vault
import io.github.zimbrel.qorvel.resources.vault_restore_known_device
import io.github.zimbrel.qorvel.resources.vault_restore_not_published
import io.github.zimbrel.qorvel.resources.vault_words_forgotten
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource

/** A vault read from a backup or a storage: it holds its keys until it is closed. */
internal interface FoundVault : AutoCloseable {
    val devices: List<VaultDevice>

    /** Makes this device one of it; those named in [without] lose their place. [isInPlace]: this device leaves the vault that it cannot read any more. */
    suspend fun restore(without: Set<String>, isInPlace: Boolean): RestoreOutcome
}

/** What a backup and the 24 words give on a device without a vault, or that lost the keys of its own. */
internal sealed interface FoundReading {
    /** The caller closes [vault]. */
    class Found(val vault: FoundVault) : FoundReading

    class Refused(val why: Opening) : FoundReading
}

/** Where a vault is taken back from. */
internal interface Restores : BackupPlaces {
    suspend fun read(name: String, words: String): FoundReading
}

/** Why this device was not made one of a vault; null when it was. */
internal fun RestoreOutcome.asRefusal(): StringResource? = when (this) {
    RestoreOutcome.RESTORED -> null
    RestoreOutcome.HAS_VAULT -> Res.string.vault_restore_has_vault
    RestoreOutcome.KNOWN_DEVICE -> Res.string.vault_restore_known_device
    RestoreOutcome.NOT_PUBLISHED -> Res.string.vault_restore_not_published
    RestoreOutcome.KEYS_NOT_KEPT -> Res.string.vault_keys_not_kept
    RestoreOutcome.CLOCK_REFUSED -> Res.string.vault_backup_clock
    RestoreOutcome.DAMAGED -> Res.string.vault_file_damaged
}

/** The [Restores] of this device, which the others will see as [description]. */
internal class DeviceRestores(
    private val folders: BackupFolders,
    private val files: BackupFiles,
    private val restore: VaultRestore,
    private val description: DeviceDescription,
) : Restores, BackupPlaces by FolderPlaces(folders, files) {

    override suspend fun read(name: String, words: String): FoundReading = when (val reading = files.read(restore, name, words)) {
        null -> FoundReading.Refused(checkNotNull(null.asRefusal()))
        is RestoreReading.WrongWords -> FoundReading.Refused(Opening.WrongWords)
        is RestoreReading.Refused -> FoundReading.Refused(checkNotNull(reading.why.asRefusal()))
        is RestoreReading.Found -> FoundReading.Found(Found(reading.vault))
    }

    private inner class Found(private val vault: RestorableVault) : FoundVault, AutoCloseable by vault {
        override val devices get() = vault.devices

        override suspend fun restore(without: Set<String>, isInPlace: Boolean) = vault.restore(description, without, isInPlace)
    }
}

/** The taking back of a vault: a backup, its 24 words, then the devices that keep their place in it. */
@Stable
internal class RestoreFlow(private val scope: CoroutineScope, private val restores: Restores, private val onRestored: () -> Unit) {
    val work = BackupWork(scope)
    val folder = ShownFolder(restores, work)
    val opening = BackupOpening(folder, work, ::open)

    /** The way back was asked for. */
    var isShown by mutableStateOf(false)
        private set

    /** It is for a device that cannot read its own vault any more, and leaves it: the user is told before anything is written. */
    var isInPlace by mutableStateOf(false)
        private set

    /** What was read, to look at before anything is written. */
    var found: FoundVault? by mutableStateOf(null)
        private set

    /** The identifiers of the devices that lose their place. */
    var without: Set<String> by mutableStateOf(emptySet())
        private set
    var isRestoring by mutableStateOf(false)
        private set
    var isRestored by mutableStateOf(false)
        private set

    /** The way out was asked for while there are words to lose. */
    var isLeaving by mutableStateOf(false)
        private set

    /** It was left meanwhile: a vault that comes afterwards is closed as it comes. */
    private var round = 0

    fun show(isInPlace: Boolean = false) {
        this.isInPlace = isInPlace
        isShown = true
        folder.look()
    }

    private suspend fun open(file: String, words: String): Opening {
        val at = round
        // A vault that is read has to be closed, even with nobody left to look at it.
        return when (val reading = withContext(NonCancellable) { restores.read(file, words) }) {
            is FoundReading.Refused -> reading.why
            is FoundReading.Found -> {
                val isLeft = at != round || !scope.isActive
                if (isLeft) reading.vault.close() else propose(reading.vault)
                Opening.Opened(if (isLeft) listOf(Said(Res.string.vault_words_forgotten)) else emptyList())
            }
        }
    }

    private fun propose(vault: FoundVault) {
        without = leavingUnlessKept(vault.devices)
        found = vault
    }

    fun toggle(device: VaultDevice) {
        if (!work.isBusy) without = if (device.id in without) without - device.id else without + device.id
    }

    fun restore() {
        val vault = found ?: return
        if (work.isBusy) return
        isRestoring = true
        work.start(onFailed = { isRestoring = false }) {
            val outcome = vault.restore(without, isInPlace)
            isRestoring = false
            val why = outcome.asRefusal()
            if (why != null) return@start listOf(Said(why))
            isRestored = true
            forgetVault()
            onRestored()
            emptyList()
        }
    }

    /** One step back; false when there is none here. */
    fun back(): Boolean {
        when {
            !isShown -> return false
            isRestoring -> Unit
            isLeaving -> stay()
            !opening.back() && !askToLeave() -> close()
        }
        return true
    }

    /**
     * The way out was asked for at once. False without words to lose: the screen is to be left. Those that opened a vault are lost with it: all 24 would
     * have to be typed again.
     */
    fun askToLeave(): Boolean {
        // What is written goes on without the vault that was read, once the app was left.
        if (!isShown || found == null && !opening.words.isStarted && !isRestoring) return false
        // What is being read or written is to be known first.
        if (!work.isBusy) isLeaving = true
        return true
    }

    /** On with what was typed. */
    fun stay() {
        isLeaving = false
    }

    /** Whoever comes back to the app may be somebody else. What is being written goes on: it is all or nothing. */
    fun forget() {
        val wasFound = found != null
        isLeaving = false
        forgetVault()
        opening.forget()
        if (wasFound && !work.isBusy) work.said = listOf(Said(Res.string.vault_words_forgotten))
    }

    /**
     * The device is not in the [state] that a vault is taken back in any more: it has one from elsewhere, for instance. What was typed and read is forgotten.
     * What is being written is let be until it ends, as the vault that is there may be the one it makes.
     */
    fun giveWay(state: VaultState?) {
        if (isShown && !isRestoring && state != if (isInPlace) VaultState.UNREADABLE else VaultState.NONE) close()
    }

    fun close() {
        forgetVault()
        opening.close()
        isLeaving = false
        isShown = false
    }

    private fun forgetVault() {
        round++
        found?.close()
        found = null
        without = emptySet()
    }
}
