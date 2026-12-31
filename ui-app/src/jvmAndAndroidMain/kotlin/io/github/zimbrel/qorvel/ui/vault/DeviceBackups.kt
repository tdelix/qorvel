package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.backup.AutomaticBackup
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.BackupFiles
import io.github.zimbrel.qorvel.core.backup.BackupFolder
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.backup.FolderCalls
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.core.backup.VaultBackup
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.StateFlow

/** Where the backups go. */
sealed interface BackupPlace {
    /** The folder of the app, which goes with it. */
    data object Own : BackupPlace

    /** The one that the user chose. */
    data class Chosen(val name: String) : BackupPlace

    /** The one that the user chose does not answer any more. */
    data object Gone : BackupPlace
}

/** The folder of the backups, that of the app unless the user chose one. What names a folder is for the platform alone. */
interface DeviceBackupFolders {
    /** Whether another app is what a folder is chosen in: whoever comes back from it may be somebody else. */
    val areChosenElsewhere: Boolean

    /** What asks the folders, for all that reads and writes there: not where the database is read, which all the rest of the app waits for. */
    val calls: FolderCalls

    /** Has [act] start again each time the folder is another one. Never returns. */
    suspend fun forEach(act: suspend () -> Unit)

    /** It blocks. Null when there is none. */
    fun current(): BackupFolder?

    /** That of the app. It blocks. Null when there is no storage. */
    fun own(): BackupFolder?

    /** The [folder] that the picker gave, for a vault to be taken back from: nothing is written down of it. */
    fun toRead(folder: String): BackupFolder

    /** What the user calls [folder]; null when it does not answer. */
    suspend fun nameOf(folder: String): String?

    /** Whether the backups go to [folder]. */
    suspend fun goTo(folder: String): Boolean

    /** Whether it is that of the app: no folder is waited for to tell. */
    suspend fun isOwn(): Boolean

    /** It waits for the folder, which is [BackupPlace.Gone] when it does not answer in time. */
    suspend fun place(): BackupPlace

    /** Has [folder] take the backups from now on; false, with nothing changed, when it does not do what a backup needs. */
    suspend fun choose(folder: String): Boolean

    /** Goes on with the one of the app. */
    suspend fun useOwn()

    /** What has the user choose one; [onChosen] gets null when nothing was, or when the device has nothing to choose one with. */
    @Composable
    fun rememberPicker(onChosen: (String?) -> Unit): () -> Unit
}

/**
 * Whether whoever is there chooses a folder: a child, whose PIN was given, does not in another app, as the PIN would have to be given again on the way back.
 */
internal fun DeviceBackupFolders.mayChoose(isChild: Boolean): Boolean = !isChild || !areChosenElsewhere

/** For what runs, when another folder is chosen meanwhile: the one there is may never answer. */
val PATIENCE = 3.seconds

/** The backups of the vault, as their screen asks for them. */
internal interface VaultBackups {
    val automatic: StateFlow<AutomaticBackupState>
    val folders: DeviceBackupFolders

    suspend fun export(): ExportedFile

    /** Those of the folder that 24 words given up still open; null when this device knows of none. */
    suspend fun ofFormerWords(): FormerBackups?

    /** Deletes the [former] ones; false when any of them is left. */
    suspend fun delete(former: FormerBackups): Boolean
}

/** The backups of the vault of this device, whose files have the name of the device [id]: it may take another one as it joins a vault. [run] is to be called as [AutomaticBackup.run] is. */
internal class DeviceBackups(
    val id: String,
    override val folders: DeviceBackupFolders,
    private val files: BackupFiles,
    private val backup: VaultBackup,
    private val kept: AutomaticBackup,
) : VaultBackups {
    override val automatic get() = kept.state

    suspend fun run() = folders.forEach(kept::run)

    override suspend fun export() = files.export(backup)

    /** What the file [name] of [from] has goes into the vault; null when it cannot be read. */
    suspend fun import(from: BackupFiles, name: String, words: String) = from.import(backup, name, words)

    override suspend fun ofFormerWords() = files.ofFormerWords(backup)

    override suspend fun delete(former: FormerBackups) = files.delete(backup, former)
}
