package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.BackupFolder
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow

/** Backups that are nowhere. */
internal class FakeBackups(override val automatic: MutableStateFlow<AutomaticBackupState> = MutableStateFlow(AutomaticBackupState())) : VaultBackups {
    override val folders = Folders()
    var exported: ExportedFile = ExportedFile.Written("qorvel-0a1b2c3d-export-2026-12-28.qorvel", emptyList())
    var former: FormerBackups? = null
    var isBroken = false
    val deleted = mutableListOf<FormerBackups>()

    override suspend fun export() = exported.also { if (folders.at != BackupPlace.Own) folders.gate?.await() }

    override suspend fun ofFormerWords() = if (isBroken) error("fictive") else former

    override suspend fun delete(former: FormerBackups): Boolean {
        deleted += former
        this.former = null
        return true
    }

    class Folders : DeviceBackupFolders {
        override var areChosenElsewhere = false
        override val calls get() = error("nothing is asked here")

        /** Has the folder that is there answer nothing for as long as it is not completed. */
        var gate: CompletableDeferred<Unit>? = null

        /** What the user chooses, null for nothing. */
        var picked: String? = "/media/key"
        var refused: String? = null
        var at: BackupPlace = BackupPlace.Own

        override suspend fun forEach(act: suspend () -> Unit) = awaitCancellation()

        override fun current(): BackupFolder? = null

        override fun own(): BackupFolder? = null

        override fun toRead(folder: String): BackupFolder = error("nothing is read here")

        override suspend fun isOwn() = at == BackupPlace.Own

        override suspend fun nameOf(folder: String) = folder

        override suspend fun goTo(folder: String) = at == BackupPlace.Chosen(folder)

        override suspend fun place(): BackupPlace = at.also { if (it != BackupPlace.Own) gate?.await() }

        override suspend fun choose(folder: String): Boolean = (folder != refused).also { if (it) at = BackupPlace.Chosen(folder) }

        override suspend fun useOwn() {
            at = BackupPlace.Own
        }

        @Composable
        override fun rememberPicker(onChosen: (String?) -> Unit): () -> Unit = { onChosen(picked) }
    }
}
