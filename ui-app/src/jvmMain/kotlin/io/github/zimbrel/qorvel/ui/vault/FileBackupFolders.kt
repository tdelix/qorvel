package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import io.github.zimbrel.qorvel.core.backup.BackupFolder
import io.github.zimbrel.qorvel.core.backup.FileBackupFolder
import io.github.zimbrel.qorvel.core.backup.FolderCalls
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_choose
import java.awt.EventQueue
import java.awt.KeyboardFocusManager
import java.io.File
import java.io.IOException
import javax.swing.JFileChooser
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.readByteArray
import org.jetbrains.compose.resources.stringResource

/**
 * The folder of the backups of a computer: [own], in that of the app, unless the user chose one.
 *
 * @param pick asks the user for a folder, under the title it is given.
 */
class FileBackupFolders(private val own: File, private val settings: DeviceSettingStore, private val ioContext: CoroutineContext, override val calls: FolderCalls, private val pick: (title: String) -> File? = ::pickFolder) :
    DeviceBackupFolders {
    /** They are waited for on [blocking]. */
    constructor(own: File, settings: DeviceSettingStore, ioContext: CoroutineContext, blocking: CoroutineDispatcher) :
        this(own, settings, ioContext, FolderCalls(blocking.limitedParallelism(FolderCalls.THREADS)))

    override val areChosenElsewhere get() = false

    override suspend fun forEach(act: suspend () -> Unit) = settings.follow(SETTING_KEY).collectLatest { act() }

    override fun current(): BackupFolder = settings.get(SETTING_KEY)?.let { ThereAlready(File(it)) } ?: own()

    override fun own(): BackupFolder = FileBackupFolder(own)

    override fun toRead(folder: String): BackupFolder = ThereAlready(File(folder).absoluteFile)

    override suspend fun nameOf(folder: String): String? = File(folder).absoluteFile.takeIf { isThere(it) }?.path

    override suspend fun goTo(folder: String): Boolean = withContext(ioContext) { settings.get(SETTING_KEY) == File(folder).absolutePath }

    override suspend fun place(): BackupPlace {
        val chosen = withContext(ioContext) { settings.get(SETTING_KEY) }?.let(::File) ?: return BackupPlace.Own
        return if (isThere(chosen)) BackupPlace.Chosen(chosen.path) else BackupPlace.Gone
    }

    override suspend fun isOwn(): Boolean = withContext(ioContext) { settings.get(SETTING_KEY) == null }

    private suspend fun isThere(folder: File): Boolean = try {
        calls.look(ThereAlready(folder)) { folder.isDirectory }
    } catch (_: IOException) {
        false
    }

    /** Given up before the folder took all of it, it changes nothing. */
    override suspend fun choose(folder: String): Boolean {
        val chosen = File(folder).absoluteFile
        try {
            calls.read(ThereAlready(chosen)) { it.tryOut() }
        } catch (_: IOException) {
            return false
        }
        withContext(ioContext + NonCancellable) { settings.put(SETTING_KEY, chosen.path) }
        return true
    }

    override suspend fun useOwn() = withContext(ioContext + NonCancellable) { settings.remove(SETTING_KEY) }

    @Composable
    override fun rememberPicker(onChosen: (String?) -> Unit): () -> Unit {
        val latest by rememberUpdatedState(onChosen)
        val title = stringResource(Res.string.vault_backup_choose)
        // After the touch that asked for it: the window goes on drawing itself under it.
        return remember(title) { { EventQueue.invokeLater { latest(pick(title)?.path) } } }
    }

    companion object {
        /** The folder that the user chose. */
        const val SETTING_KEY = "backup_folder"
    }
}

/** [folder], that is never made: that of a disk that is not plugged in would be made in its place, and would fill another one. */
private class ThereAlready(private val folder: File, private val files: FileBackupFolder = FileBackupFolder(folder)) : BackupFolder by files {
    override val isOfTheApp get() = false

    override fun files() = there { files.files() }

    override fun write(name: String, content: Source) = there { files.write(name, content) }

    private fun <T> there(act: () -> T): T = if (folder.isDirectory) act() else throw IOException("no such folder")
}

/** All that a backup does there, on files of its own. */
private fun BackupFolder.tryOut() {
    try {
        for (content in listOf("former", "latter")) {
            write("$TRIAL.new", Buffer().apply { write(content.encodeToByteArray()) })
            rename("$TRIAL.new", TRIAL)
            val held = read(TRIAL).use { it.readByteArray() }
            if (TRIAL !in files() || !held.contentEquals(content.encodeToByteArray())) throw IOException("not what was written")
        }
    } finally {
        delete("$TRIAL.new")
        delete(TRIAL)
    }
}

private const val TRIAL = "qorvel-trial"

/** Asks for a folder, under [title], over the window in use; null when none is chosen. On the thread of the windows. */
fun pickFolder(title: String): File? {
    val chooser = JFileChooser().apply {
        dialogTitle = title
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    val window = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
    return if (chooser.showDialog(window, title) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}
