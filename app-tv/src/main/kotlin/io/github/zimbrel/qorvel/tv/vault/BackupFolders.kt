package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.zimbrel.qorvel.core.backup.AutomaticBackup
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.BackupFiles
import io.github.zimbrel.qorvel.core.backup.BackupFolder
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.backup.FileBackupFolder
import io.github.zimbrel.qorvel.core.backup.FolderCalls
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.core.backup.VaultBackup
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/** Where the backups go. */
internal sealed interface BackupPlace {
    /** The folder of the app, which goes with it. */
    data object Own : BackupPlace

    /** The one that the user chose. */
    data class Chosen(val name: String) : BackupPlace

    /** The one that the user chose does not answer any more. */
    data object Gone : BackupPlace
}

/** The folder of the backups that a screen is about. */
internal interface BackupPlaces {
    /** Whether it is that of the app: no folder is waited for to tell. */
    suspend fun isOwn(): Boolean

    /** It waits for the folder, which is [BackupPlace.Gone] when it does not answer in time. */
    suspend fun place(): BackupPlace

    /** Goes on with [folder]; false, with nothing changed, when it does not do what is needed of it. */
    suspend fun choose(folder: Uri): Boolean

    /** Goes on with the one of the app. */
    suspend fun useOwn()

    /** The backups there, the latest first; null when they cannot be read. */
    suspend fun files(): List<BackupFile>?
}

/** The backups of the vault of this device, in the one folder that they are written to and read from. */
internal interface Backups : BackupPlaces {
    val automatic: StateFlow<AutomaticBackupState>

    suspend fun export(): ExportedFile

    /** Null when the file cannot be read. */
    suspend fun import(name: String, words: String): ImportOutcome?

    /** Those of the folder that 24 words given up still open; null when this device knows of none. */
    suspend fun ofFormerWords(): FormerBackups?

    /** Deletes the [former] ones; false when any of them is left. */
    suspend fun delete(former: FormerBackups): Boolean
}

/** Keeps which folder it is: that of the app unless the user chose one, which has to go on being allowed after a restart. [calls]: the one for all that asks them. */
internal class BackupFolders(private val context: Context, private val settings: DeviceSettingStore, private val ioContext: CoroutineContext, private val calls: FolderCalls) {
    private val resolver get() = context.contentResolver

    /** Has [act] start again each time the folder is another one. Never returns. */
    suspend fun forEach(act: suspend () -> Unit) = settings.follow(SETTING_KEY).collectLatest { act() }

    /** It blocks. Null when there is no storage. */
    fun current(): BackupFolder? = chosen() ?: own()

    /** That of the app. It blocks. Null when there is no storage. */
    fun own(): BackupFolder? = context.getExternalFilesDir(OWN)?.let(::FileBackupFolder)

    /** Whether the backups go to [folder]. It blocks. */
    fun goTo(folder: Uri): Boolean = settings.get(SETTING_KEY) == "$folder"

    /** Whether they go to that of the app. */
    suspend fun isOwn(): Boolean = withContext(ioContext) { settings.get(SETTING_KEY) == null }

    /** What the user calls [folder]; null when it does not answer. */
    suspend fun nameOf(folder: DocumentBackupFolder): String? = try {
        calls.look(folder) { folder.name() }
    } catch (_: IOException) {
        null
    }

    private fun chosen() = settings.get(SETTING_KEY)?.let { DocumentBackupFolder(resolver, Uri.parse(it)) }

    suspend fun place(): BackupPlace {
        val chosen = withContext(ioContext) { chosen() } ?: return BackupPlace.Own
        return nameOf(chosen)?.let(BackupPlace::Chosen) ?: BackupPlace.Gone
    }

    /** Has [folder] take the backups from now on; false, with nothing changed, when it does not do what a backup needs. */
    suspend fun choose(folder: Uri): Boolean {
        // Tried on what the picker gave, before any of it is taken: giving that back would use it up, and the user could not say yes again.
        try {
            calls.read(DocumentBackupFolder(resolver, folder)) { it.tryOut() }
        } catch (_: IOException) {
            return false
        }
        // Not where the folder is waited for: given up before, it changes nothing.
        return withContext(ioContext + NonCancellable) {
            try {
                resolver.takePersistableUriPermission(folder, ALLOWED)
            } catch (_: SecurityException) {
                return@withContext false
            }
            val former = settings.get(SETTING_KEY)
            settings.put(SETTING_KEY, "$folder")
            if (former != null && former != "$folder") release(former)
            true
        }
    }

    suspend fun useOwn() {
        withContext(ioContext + NonCancellable) {
            val former = settings.get(SETTING_KEY)
            settings.remove(SETTING_KEY)
            former?.let(::release)
        }
    }

    private fun release(folder: String) {
        try {
            resolver.releasePersistableUriPermission(Uri.parse(folder), ALLOWED)
        } catch (_: SecurityException) {
            // It was taken back already.
        }
    }

    /** All that a backup does there, on files of its own. */
    private fun BackupFolder.tryOut() {
        try {
            for (content in listOf("former", "latter")) {
                write(TRIAL + NEW, Buffer().apply { write(content.encodeToByteArray()) })
                rename(TRIAL + NEW, TRIAL)
                val held = read(TRIAL).use { it.readByteArray() }
                if (TRIAL !in files() || !held.contentEquals(content.encodeToByteArray())) throw IOException("not what was written")
            }
        } finally {
            delete(TRIAL + NEW)
            delete(TRIAL)
        }
    }

    internal companion object {
        /** The folder that the user chose, as Android names it. */
        const val SETTING_KEY = "backup_folder"
        const val OWN = "backups"
        private const val TRIAL = "qorvel-trial"
        private const val NEW = ".new"
        private const val ALLOWED = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

/** The [Backups] of this device. [run] keeps the automatic one, in the folder of the moment; it is to be called as [AutomaticBackup.run] is. */
internal class DeviceBackups(
    private val folders: BackupFolders,
    private val files: BackupFiles,
    private val backup: VaultBackup,
    private val kept: AutomaticBackup,
) : Backups {
    override val automatic get() = kept.state

    override suspend fun isOwn() = folders.isOwn()

    override suspend fun place() = folders.place()

    override suspend fun choose(folder: Uri) = folders.choose(folder)

    override suspend fun useOwn() = folders.useOwn()

    override suspend fun files() = files.list()

    suspend fun run() = folders.forEach(kept::run)

    override suspend fun export() = files.export(backup)

    override suspend fun import(name: String, words: String) = files.import(backup, name, words)

    override suspend fun ofFormerWords() = files.ofFormerWords(backup)

    override suspend fun delete(former: FormerBackups) = files.delete(backup, former)
}
