package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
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
                    } catch (_: IllegalStateException) {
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
