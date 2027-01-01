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
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.StoppableExchange
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_folder_refused
import io.github.zimbrel.qorvel.resources.vault_words_forgotten
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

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

/**
 * The [Restores] of this device, which the others will see as [description]; none writes anything of the vault before [exchange] is over ([aside]). [files] are those of [folder], and not of
 * the [folders] of the backups, and [by] gives the PINs that were given.
 */
internal fun deviceRestores(
    exchange: StoppableExchange,
    folders: BackupFolders,
    folder: ReadFolder,
    files: BackupFiles,
    restore: VaultRestore,
    description: DeviceDescription,
    by: () -> List<PinPass> = { emptyList() },
): Restores = DeviceRestores(folders, folder, files, restore, description, by).aside(exchange)

private class DeviceRestores(
    private val folders: BackupFolders,
    private val folder: ReadFolder,
    private val files: BackupFiles,
    private val restore: VaultRestore,
    private val description: DeviceDescription,
    private val by: () -> List<PinPass>,
) : Restores {
    override suspend fun isOwn() = folder.isOwn()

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
        override val members get() = found.members
        override val from get() = DevicesFrom.BACKUP

        override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean) = found.restore(description, without, isInPlace, by())
    }
}

/** The folder [name], where the vault was taken back from, may take the backups as well: they go to [now] otherwise. */
internal data class FolderToKeep(val name: String, val now: BackupPlace)

/** The taking back of a vault: a backup, its 24 words, the devices that keep their place in it, then whether the backups go where that one was. */
@Stable
internal class RestoreFlow(private val scope: CoroutineScope, private val restores: Restores, private val onRestored: () -> Unit) {
    val work = BackupWork(scope)
    val folder = ShownFolder(restores, work)
    val opening = BackupOpening(folder, work, onLeft = { round++ }, ::open)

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
        places.propose(vault.devices, vault.from, vault.returning, members = vault.members)
        found = vault
    }

    fun answer(device: VaultDevice, isKept: Boolean) {
        if (!work.isBusy) places.answer(device, isKept)
    }

    fun restore() {
        val vault = found ?: return
        if (work.isBusy) return
        val agreed = places.agreed() ?: return
        val at = round
        work.start(onFailed = { isRestoring = false }) {
            // Looked at before anything is written: nothing is to fail once the vault is back. Until then it may be left.
            val folder = restores.toKeep()?.let { FolderToKeep(it, restores.backupPlace()) }
            if (at != round) return@start listOf(Said(Res.string.vault_words_forgotten))
            isRestoring = true
            isLeaving = false
            val outcome = vault.restore(agreed.without, agreed.confirmed, agreed.along, isInPlace)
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
        // The folder may never answer: it takes nothing from then on.
        work.stop()
        work.leave()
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
        // What is being written is to be known first.
        if (!isRestoring) isLeaving = true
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
        // What is written is all or nothing, and so is the folder that was said yes to.
        if (!isRestoring && toKeep == null) {
            work.stop()
            work.leave()
        }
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
