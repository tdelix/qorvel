package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.crypto.MOST_STATE_BYTES
import io.github.zimbrel.qorvel.core.crypto.readBackupHead
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.vault.NewWords
import io.github.zimbrel.qorvel.core.vault.untilDone
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlinx.io.readByteArray
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** A file of the folder of the backups, of this device or of another one. */
data class BackupFile(val name: String, val writtenAt: Instant)

/**
 * The backups [files] that the 24 words given up still open, and those in force do not. [isReplaced] tells whether one that the words in force open is
 * beside them, by what it says of itself: whether it opens is not known.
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

/**
 * The backups the user asks for, in the [folder] where the automatic one goes as well.
 *
 * @param folderContext as [AutomaticBackup] has it, and [calls].
 */
class BackupFiles(
    private val database: QorvelDatabase,
    deviceId: String,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val folder: () -> BackupFolder?,
    folderContext: CoroutineContext = ioContext,
    private val calls: FolderCalls = FolderCalls(folderContext),
) {
    private val name = AutomaticBackup.nameOf(deviceId) + "-export-"

    /** The backups there, the latest first; null when the folder cannot be read. */
    suspend fun list(): List<BackupFile>? = look { folder ->
        folder.files().filterKeys { it.endsWith(AutomaticBackup.EXTENSION) }.map { (name, at) -> BackupFile(name, at) }
            .sortedWith(compareByDescending(BackupFile::writtenAt).thenBy(BackupFile::name))
    }

    /**
     * The backups there that former words of the vault of [backup] still open; null when there is none, as far as this device knows, or when the folder
     * cannot be read. A copy made elsewhere is beyond its reach.
     */
    suspend fun ofFormerWords(backup: VaultBackup): FormerBackups? {
        val words = backup.newWords() ?: return null
        val files = list().orEmpty()
        val told = there({ it, act -> read(it, act) }) { folder -> files.mapNotNull { file -> folder.isFormer(file.name, words)?.let { file to it } } }.orEmpty()
        val (former, later) = told.partition { it.second }
        return if (former.isEmpty()) null else FormerBackups(former.map { it.first }, isReplaced = later.isNotEmpty())
    }

    /**
     * Deletes the [former] ones, once a new one of all that this device holds is written beside them and read back: without the words nothing tells whether
     * another one that is there still opens, and these may be the last good ones. False when any of them is left.
     */
    suspend fun delete(backup: VaultBackup, former: FormerBackups): Boolean {
        val words = backup.newWords() ?: return false
        val written = export(backup)
        // A source that it does not bring back whole may be so in a former one.
        if (written !is ExportedFile.Written || written.leftOut.isNotEmpty()) return false
        // Asked again of each: the automatic one takes the place of the one before under the same name.
        return there({ it, act -> write(it, act) }) { folder -> former.files.map { it.name }.filter { folder.isFormer(it, words) == true }.forEach(folder::delete) } != null
    }

    /** Whether former words open the backup [name], and not those in force; null when it is not one of the vault, or cannot be read. */
    private fun BackupFolder.isFormer(name: String, words: NewWords): Boolean? = try {
        read(name).use(::readBackupHead)?.takeIf { it.vault == words.vault }?.let { it.epoch < words.epoch }
    } catch (_: IOException) {
        null
    }

    /** Writes a file that nothing but another one of the same day replaces. It is read back before it takes its name. */
    suspend fun export(backup: VaultBackup): ExportedFile {
        val content = Buffer()
        return when (val outcome = backup.export(content)) {
            ExportOutcome.NoVault -> ExportedFile.NoVault
            ExportOutcome.ClockRefused -> ExportedFile.ClockRefused
            ExportOutcome.TooLarge -> ExportedFile.TooLarge
            is ExportOutcome.Done -> {
                val file = name + dayOf(clock.now()) + AutomaticBackup.EXTENSION
                there({ it, act -> write(it, act) }) { it.replace(file, content) } ?: return ExportedFile.FolderRefused
                val names = untilDone(ioContext) { database.sourceQueries.selectAll().executeAsList() }.associate { it.id to it.name }
                ExportedFile.Written(file, outcome.leftOut.map { names[it] ?: it })
            }
        }
    }

    private fun BackupFolder.replace(name: String, content: Buffer) {
        val written = "$name.new"
        val expected = content.copy()
        try {
            write(written, content)
            if (!read(written).use { it.holds(expected) }) throw IOException("The folder does not give back what it took")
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

    /** Whether this gives [expected] and nothing else. */
    private fun Source.holds(expected: Buffer): Boolean {
        val chunk = ByteArray(CHUNK_BYTES)
        while (true) {
            val count = readAtMostTo(chunk)
            if (count == -1) return expected.exhausted()
            if (!expected.request(count.toLong()) || !expected.readByteArray(count).contentEquals(chunk.copyOf(count))) return false
        }
    }

    /** As [VaultBackup.import]; null when the file cannot be read. */
    suspend fun import(backup: VaultBackup, name: String, words: String): ImportOutcome? = reading(name) { backup.import(it, words) }

    /** As [VaultRestore.read]; null when the file cannot be read. */
    suspend fun read(restore: VaultRestore, name: String, words: String): RestoreReading? = reading(name) { restore.read(it, words) }

    /** The file is read whole where the folder is waited for, then what it holds is taken up where the database is. */
    private suspend fun <T : Any> reading(name: String, use: suspend (Source) -> T): T? = there({ it, act -> read(it, act) }) { it.read(name).content() }?.let { use(it) }

    /** Up to what no backup exceeds: a longer file, which is none, is as one that was cut. */
    private fun Source.content(): Buffer {
        val content = Buffer()
        try {
            while (content.size < MOST_FILE_BYTES && readAtMostTo(content, CHUNK_BYTES.toLong()) != -1L) Unit
        } finally {
            try {
                close()
            } catch (_: IOException) {
                // It was read, or what stopped the reading is what counts.
            }
        }
        return content
    }

    private suspend fun <T : Any> look(use: (BackupFolder) -> T): T? = there({ it, act -> look(it, act) }, use)

    /** What [use] gives when it is [asked], null when the folder is not there, refuses or is silent. */
    private suspend fun <T : Any> there(asked: suspend FolderCalls.(BackupFolder, (BackupFolder) -> T) -> T, use: (BackupFolder) -> T): T? = try {
        withContext(ioContext) { folder() }?.let { calls.asked(it, use) }
    } catch (_: IOException) {
        null
    }

    private companion object {
        const val CHUNK_BYTES = 64 * 1024

        /** With room for what the encryption adds. */
        const val MOST_FILE_BYTES = MOST_STATE_BYTES + 1024 * 1024
    }
}
