package io.github.zimbrel.qorvel.tv.vault

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.BackupFiles
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.RestorableVault
import io.github.zimbrel.qorvel.core.backup.RestoreReading
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.backup.VaultRestore
import io.github.zimbrel.qorvel.core.sync.StoppableExchange
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.resources.vault_file_damaged
import io.github.zimbrel.qorvel.resources.vault_folder_refused
import io.github.zimbrel.qorvel.resources.vault_keys_not_kept
import io.github.zimbrel.qorvel.resources.vault_restore_has_vault
import io.github.zimbrel.qorvel.resources.vault_restore_known_device
import io.github.zimbrel.qorvel.resources.vault_restore_not_published
import io.github.zimbrel.qorvel.resources.vault_storage_others_may_be_out
import io.github.zimbrel.qorvel.resources.vault_storage_others_out
import io.github.zimbrel.qorvel.resources.vault_storage_too_old
import io.github.zimbrel.qorvel.resources.vault_words_forgotten
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource

/** A vault read from a backup or a storage: it holds its keys until it is closed. */
internal interface FoundVault : AutoCloseable {
    /** Its identifier. */
    val vault: String
    val devices: List<VaultDevice>

    /** Where these were read. */
    val from: DevicesFrom

    /** Those of [devices] that lost their place already, as this device knew: they are not given it back unless the user says so. */
    val returning: Set<String> get() = emptySet()

    /** Which device took this one out of the vault: it loses its place, with those that it let in, unless the user says otherwise. */
    val takenOut: TakenOut? get() = null

    /** What the user said by a former try, which came to nothing: those that it was to take out may have no access already, and lose their place unless the user says otherwise. */
    val formerChoice: PlacesChosen? get() = null

    /** Those of [devices] that came by one that the user took out by that try, whoever took it out in the end: they lose their place unless the user says otherwise. */
    val cameBy: Set<String> get() = emptySet()

    /** What came last where they were read is read by no device: one that was taken out may be in [devices] again. */
    val isEndUnreadable: Boolean get() = false

    /** What this device last knew of the vault is not there. */
    val isUnlikeHeld: Boolean get() = false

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
    /** Where the backups of this device go, whatever is read. */
    suspend fun backupPlace(): BackupPlace

    suspend fun read(name: String, words: String): FoundReading

    /** The name of the folder that was chosen here, null when there is nothing to ask of it: the backups go there already, or it is gone. */
    suspend fun toKeep(): String?

    /** Has that folder take the backups from now on; false, with nothing changed, when it does not do what a backup needs. */
    suspend fun keep(): Boolean
}

/** Why this device was not made one of a vault; null when it was. */
internal fun RestoreOutcome.asRefusal(): StringResource? = when (this) {
    RestoreOutcome.RESTORED -> null
    RestoreOutcome.HAS_VAULT -> Res.string.vault_restore_has_vault
    RestoreOutcome.KNOWN_DEVICE -> Res.string.vault_restore_known_device
    RestoreOutcome.NOT_PUBLISHED -> Res.string.vault_restore_not_published
    RestoreOutcome.OTHERS_OUT -> Res.string.vault_storage_others_out
    RestoreOutcome.OTHERS_MAY_BE_OUT -> Res.string.vault_storage_others_may_be_out
    RestoreOutcome.STORAGE_TOO_OLD -> Res.string.vault_storage_too_old
    RestoreOutcome.KEYS_NOT_KEPT -> Res.string.vault_keys_not_kept
    RestoreOutcome.CLOCK_REFUSED -> Res.string.vault_backup_clock
    RestoreOutcome.DAMAGED -> Res.string.vault_file_damaged
}

/**
 * The [Restores] of this device, which the others will see as [description]; none writes anything of the vault before [exchange] is over ([aside]). [files] are those of [folder], and not of
 * the [folders] of the backups.
 */
internal fun deviceRestores(
    exchange: StoppableExchange,
    folders: BackupFolders,
    folder: ReadFolder,
    files: BackupFiles,
    restore: VaultRestore,
    description: DeviceDescription,
): Restores = DeviceRestores(folders, folder, files, restore, description).aside(exchange)

private class DeviceRestores(
    private val folders: BackupFolders,
    private val folder: ReadFolder,
    private val files: BackupFiles,
    private val restore: VaultRestore,
    private val description: DeviceDescription,
) : Restores {
    override suspend fun place() = folder.place()

    override suspend fun choose(folder: Uri): Boolean {
        this.folder.choose(folder)
        return true
    }

    override suspend fun useOwn() = folder.useOwn()

    override suspend fun files() = files.list()

    override suspend fun backupPlace() = folders.place()

    override suspend fun toKeep() = folder.toKeep()

    override suspend fun keep() = folder.keep()

    override suspend fun read(name: String, words: String): FoundReading = when (val reading = files.read(restore, name, words)) {
        null -> FoundReading.Refused(checkNotNull(null.asRefusal()))
        is RestoreReading.WrongWords -> FoundReading.Refused(Opening.WrongWords)
        is RestoreReading.Refused -> FoundReading.Refused(checkNotNull(reading.why.asRefusal()))
        is RestoreReading.Found -> FoundReading.Found(Found(reading.vault))
    }

    private inner class Found(private val found: RestorableVault) : FoundVault, AutoCloseable by found {
        override val vault get() = found.vault
        override val devices get() = found.devices
        override val from get() = DevicesFrom.BACKUP

        override suspend fun restore(without: Set<String>, isInPlace: Boolean) = found.restore(description, without, isInPlace)
    }
}

/** The folder [name], where the vault was taken back from, may take the backups as well: they go to [now] otherwise. */
internal data class FolderToKeep(val name: String, val now: BackupPlace)

/** The taking back of a vault: a backup, its 24 words, the devices that keep their place in it, then whether the backups go where that one was. */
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

    val places = DevicePlaces()
    var isRestoring by mutableStateOf(false)
        private set
    var isRestored by mutableStateOf(false)
        private set

    /** The way out was asked for while there are words to lose. */
    var isLeaving by mutableStateOf(false)
        private set

    /** What is asked once the vault is back; null when there is nothing to ask, or once it is answered. */
    var toKeep: FolderToKeep? by mutableStateOf(null)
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
        places.propose(vault.devices, vault.from, vault.returning)
        found = vault
    }

    fun answer(device: VaultDevice, isKept: Boolean) {
        if (!work.isBusy) places.answer(device, isKept)
    }

    fun restore() {
        val vault = found ?: return
        if (work.isBusy) return
        isRestoring = true
        work.start(onFailed = { isRestoring = false }) {
            // Looked at before anything is written: nothing is to fail once the vault is back.
            val folder = restores.toKeep()?.let { FolderToKeep(it, restores.backupPlace()) }
            val outcome = vault.restore(places.without, isInPlace)
            isRestoring = false
            val why = outcome.asRefusal()
            if (why != null) return@start listOf(Said(why))
            toKeep = folder
            isRestored = true
            forgetVault()
            onRestored()
            emptyList()
        }
    }

    /** Has the backups go where the vault came from. A folder that does not take them is told, and is asked for again. */
    fun keepFolder() = work.start {
        if (!restores.keep()) return@start listOf(Said(Res.string.vault_folder_refused))
        toKeep = null
        emptyList()
    }

    /** Leaves the backups where they go. */
    fun leaveFolder() {
        if (work.isBusy) return
        toKeep = null
        work.said = emptyList()
    }

    /** One step back; false when there is none here. */
    fun back(): Boolean {
        when {
            toKeep != null -> leaveFolder()
            !isShown -> return false
            isRestoring -> Unit
            isLeaving -> stay()
            places.leaveQuestion() -> Unit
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
     * What is being written is let be until it ends, as the vault that is there may be the one it makes; so is what is asked once that one is back.
     */
    fun giveWay(state: VaultState?) {
        if (isShown && !isRestoring && toKeep == null && state != if (isInPlace) VaultState.UNREADABLE else VaultState.NONE) close()
    }

    fun close() {
        forgetVault()
        opening.close()
        isLeaving = false
        toKeep = null
        isShown = false
    }

    private fun forgetVault() {
        round++
        found?.close()
        found = null
        places.clear()
    }
}
