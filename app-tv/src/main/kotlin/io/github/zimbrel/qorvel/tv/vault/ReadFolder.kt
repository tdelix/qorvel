package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.net.Uri
import io.github.zimbrel.qorvel.core.backup.BackupFolder
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext

/**
 * Where a vault is taken back from: the folder of the backups, that of [folders], until another one is chosen here. That one is only read, on what
 * Android allows until it is started again, and nothing is written down of it unless it is to be [keep]t: it may be a key that is locked, or gone
 * the day after.
 */
internal class ReadFolder(private val context: Context, private val folders: BackupFolders, private val ioContext: CoroutineContext) {
    private sealed interface Read {
        data object Own : Read

        class Chosen(val uri: Uri, val folder: DocumentBackupFolder) : Read
    }

    /** Null for that of the backups. */
    @Volatile
    private var read: Read? = null

    /** It blocks. Null when there is no storage. */
    fun current(): BackupFolder? = when (val read = read) {
        null -> folders.current()
        Read.Own -> folders.own()
        is Read.Chosen -> read.folder
    }

    suspend fun place(): BackupPlace = when (val read = read) {
        null -> folders.place()
        Read.Own -> BackupPlace.Own
        is Read.Chosen -> name(read)?.let(BackupPlace::Chosen) ?: BackupPlace.Gone
    }

    /** Whether it can be read is seen as its files are. */
    suspend fun choose(folder: Uri) {
        folders.choose(folder)
        read = Read.Chosen(folder, DocumentBackupFolder(context.contentResolver, folder))
    }

    fun useOwn() {
        read = Read.Own
    }

    /** The name of the one that was chosen here, null when the backups go there already, or when it does not answer any more. */
    suspend fun toKeep(): String? = (read as? Read.Chosen)?.takeUnless { withContext(ioContext) { folders.goTo(it.uri) } }?.let { name(it) }

    /** Has the one that was chosen here take the backups from now on; false, with nothing changed, when it does not do what a backup needs. */
    suspend fun keep(): Boolean = (read as? Read.Chosen)?.let { folders.choose(it.uri) } ?: true

    private suspend fun name(read: Read.Chosen): String? = withContext(ioContext) {
        try {
            read.folder.name()
        } catch (_: IOException) {
            null
        }
    }
}
