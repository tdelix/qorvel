package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.backup.BackupFolder
import io.github.zimbrel.qorvel.core.backup.FolderCalls
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.ui.vault.BackupPlace as TouchPlace
import io.github.zimbrel.qorvel.ui.vault.DeviceBackupFolders
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The [BackupFolders] of the interface of the TV, for that of a finger: one device has one folder for its backups, whichever of the two is open. They are waited
 * for on [blocking].
 */
internal fun touchBackupFolders(context: Context, settings: DeviceSettingStore, ioContext: CoroutineContext, blocking: CoroutineDispatcher): DeviceBackupFolders {
    val calls = FolderCalls(blocking.limitedParallelism(FolderCalls.THREADS))
    return TouchBackupFolders(context, BackupFolders(context, settings, ioContext, calls), ioContext, calls)
}

private class TouchBackupFolders(private val context: Context, private val folders: BackupFolders, private val ioContext: CoroutineContext, override val calls: FolderCalls) : DeviceBackupFolders {
    /** The picker of Android is an app of its own. */
    override val areChosenElsewhere get() = true

    override suspend fun forEach(act: suspend () -> Unit) = folders.forEach(act)

    override fun current(): BackupFolder? = folders.current()

    override fun own(): BackupFolder? = folders.own()

    override fun toRead(folder: String): BackupFolder = document(folder)

    override suspend fun nameOf(folder: String): String? = folders.nameOf(document(folder))

    override suspend fun goTo(folder: String): Boolean = withContext(ioContext) { folders.goTo(Uri.parse(folder)) }

    private fun document(folder: String) = DocumentBackupFolder(context.contentResolver, Uri.parse(folder))

    override suspend fun isOwn(): Boolean = withContext(ioContext) { folders.isOwn() }

    override suspend fun place(): TouchPlace = when (val place = folders.place()) {
        BackupPlace.Own -> TouchPlace.Own
        is BackupPlace.Chosen -> TouchPlace.Chosen(place.name)
        BackupPlace.Gone -> TouchPlace.Gone
    }

    override suspend fun choose(folder: String): Boolean = folders.choose(Uri.parse(folder))

    override suspend fun useOwn() = folders.useOwn()

    @Composable
    override fun rememberPicker(onChosen: (String?) -> Unit): () -> Unit = rememberFolderPicker { onChosen(it?.toString()) }
}
