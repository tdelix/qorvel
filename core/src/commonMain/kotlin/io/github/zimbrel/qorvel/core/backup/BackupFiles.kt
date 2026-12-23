package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.crypto.readBackupHead
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.vault.NewWords
import io.github.zimbrel.qorvel.core.vault.untilDone
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** A file of the folder of the backups, of this device or of another one. */
data class BackupFile(val name: String, val writtenAt: Instant)

/**
 * The backups [files] that the 24 words given up still open, and those in force do not. [isReplaced] tells whether one that the words in force open is
 * beside them: without it, they are all there is.
 */
data class FormerBackups(val files: List<BackupFile>, val isReplaced: Boolean)

/** What became of a backup that was asked for. */
sealed interface ExportedFile {
    /** It is the file [name]. [leftOut] names the sources it does not bring back whole, as in [ExportOutcome.Done]. */
    data class Written(val name: String, val leftOut: List<String>) : ExportedFile

    data object NoVault : ExportedFile

    data object ClockRefused : ExportedFile

    data object TooLarge : ExportedFile

    /** There is no folder, or it takes nothing. */
    data object FolderRefused : ExportedFile
}

/** The backups the user asks for, in the [folder] where the automatic one goes as well. */
class BackupFiles(
    private val database: QorvelDatabase,
    deviceId: String,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val folder: () -> BackupFolder?,
) {
    private val name = AutomaticBackup.nameOf(deviceId) + "-export-"

    /** The backups there, the latest first; null when the folder cannot be read. */
    suspend fun list(): List<BackupFile>? = withContext(ioContext) {
        attempt { folder ->
            folder.files().filterKeys { it.endsWith(AutomaticBackup.EXTENSION) }.map { (name, at) -> BackupFile(name, at) }
                .sortedWith(compareByDescending(BackupFile::writtenAt).thenBy(BackupFile::name))
        }
    }

    /**
     * The backups there that former words of the vault of [backup] still open; null when there is none, as far as this device knows, or when the folder
     * cannot be read. A copy made elsewhere is beyond its reach.
     */
    suspend fun ofFormerWords(backup: VaultBackup): FormerBackups? {
        val words = backup.newWords() ?: return null
        val files = list().orEmpty()
        val told = withContext(ioContext) { attempt { folder -> files.mapNotNull { file -> folder.isFormer(file.name, words)?.let { file to it } } } }.orEmpty()
        val (former, later) = told.partition { it.second }
        return if (former.isEmpty()) null else FormerBackups(former.map { it.first }, isReplaced = later.isNotEmpty())
    }

    /** Deletes the [former] ones, if one that the words in force open is there still. False when any of them is left. */
    suspend fun delete(backup: VaultBackup, former: FormerBackups): Boolean {
        val words = backup.newWords() ?: return false
        if (ofFormerWords(backup)?.isReplaced != true) return false
        return untilDone(ioContext) {
            // Asked again of each: the automatic one takes the place of the one before under the same name.
            attempt { folder -> former.files.map { it.name }.filter { folder.isFormer(it, words) == true }.forEach(folder::delete) } != null
        }
    }

    /** Whether former words open the backup [name], and not those in force; null when it is not one of the vault, or cannot be read. */
    private fun BackupFolder.isFormer(name: String, words: NewWords): Boolean? = try {
        read(name).use(::readBackupHead)?.takeIf { it.vault == words.vault }?.let { it.epoch < words.epoch }
    } catch (_: IOException) {
        null
    }

    /** Writes a file that nothing but another one of the same day replaces. */
    suspend fun export(backup: VaultBackup): ExportedFile {
        val content = Buffer()
        return when (val outcome = backup.export(content)) {
            ExportOutcome.NoVault -> ExportedFile.NoVault
            ExportOutcome.ClockRefused -> ExportedFile.ClockRefused
            ExportOutcome.TooLarge -> ExportedFile.TooLarge
            is ExportOutcome.Done -> untilDone(ioContext) {
                val file = name + dayOf(clock.now()) + AutomaticBackup.EXTENSION
                attempt { it.replace(file, content) } ?: return@untilDone ExportedFile.FolderRefused
                val names = database.sourceQueries.selectAll().executeAsList().associate { it.id to it.name }
                ExportedFile.Written(file, outcome.leftOut.map { names[it] ?: it })
            }
        }
    }

    private fun BackupFolder.replace(name: String, content: Source) {
        val written = "$name.new"
        try {
            write(written, content)
            rename(written, name)
        } catch (e: IOException) {
            try {
                delete(written)
            } catch (_: IOException) {
                // What stopped the writing is what counts.
            }
            throw e
        }
    }

    /** As [VaultBackup.import]; null when the file cannot be read. */
    suspend fun import(backup: VaultBackup, name: String, words: String): ImportOutcome? = reading(name) { backup.import(it, words) }

    /** As [VaultRestore.read]; null when the file cannot be read. */
    suspend fun read(restore: VaultRestore, name: String, words: String): RestoreReading? = reading(name) { restore.read(it, words) }

    private suspend fun <T : Any> reading(name: String, use: suspend (Source) -> T): T? = try {
        withContext(ioContext) { folder()?.read(name) }?.let { source ->
            try {
                use(source)
            } finally {
                untilDone(ioContext) {
                    try {
                        source.close()
                    } catch (_: IOException) {
                        // It was read: what came of it may hold keys, which the caller has to close.
                    }
                }
            }
        }
    } catch (_: IOException) {
        null
    }

    private fun <T : Any> attempt(use: (BackupFolder) -> T): T? = try {
        folder()?.let(use)
    } catch (_: IOException) {
        null
    }
}
