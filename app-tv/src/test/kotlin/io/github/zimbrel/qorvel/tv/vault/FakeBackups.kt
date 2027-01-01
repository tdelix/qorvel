package io.github.zimbrel.qorvel.tv.vault

import android.net.Uri
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow

/** Backups that are not there. */
internal class FakeBackups(private var folder: BackupPlace = BackupPlace.Own) : Backups {
    override val automatic = MutableStateFlow(AutomaticBackupState(WRITTEN_AT))
    var listed: List<BackupFile>? = listOf(
        BackupFile("qorvel-3f0c7a52.qorvel", WRITTEN_AT),
        BackupFile("qorvel-3f0c7a52-2026-07-13.qorvel", Instant.parse("2026-07-13T19:05:00Z")),
    )
    var isAccepting = true
    var exported: ExportedFile = ExportedFile.Written("qorvel-3f0c7a52-export-2026-07-14.qorvel", emptyList())

    /** What each import gives, one after the other; the last one stays. */
    var outcomes: List<ImportOutcome?> = listOf(ImportOutcome.DONE)
    val imports = mutableListOf<Pair<String, String>>()
    var exports = 0
    var isBroken = false

    /** They did not come yet. */
    var isLate = false

    /** What the words of before still open. */
    var former: FormerBackups? = null
    var isKeeping = false

    /** Has an import wait for it. */
    var gate: CompletableDeferred<Unit>? = null

    /** The folder that never answers. */
    var silent: BackupPlace? = null

    /** As the user did before. */
    fun goTo(place: BackupPlace) {
        folder = place
    }

    private suspend fun answering() {
        if (folder == silent) awaitCancellation()
    }

    override suspend fun isOwn(): Boolean {
        if (isLate) throw IllegalStateException("fictive")
        return folder == BackupPlace.Own
    }

    override suspend fun place() = folder.also { answering() }

    override suspend fun choose(folder: Uri): Boolean {
        if (isAccepting) this.folder = BackupPlace.Chosen(folder.lastPathSegment.orEmpty())
        return isAccepting
    }

    override suspend fun useOwn() {
        folder = BackupPlace.Own
    }

    override suspend fun files() = listed.also { answering() }

    override suspend fun export(): ExportedFile {
        exports++
        gate?.await()
        if (isBroken) throw IllegalStateException("fictive")
        return exported
    }

    override suspend fun import(name: String, words: String): ImportOutcome? {
        imports += name to words
        gate?.await()
        if (isBroken) throw IllegalStateException("fictive")
        return outcomes[(imports.size - 1).coerceAtMost(outcomes.lastIndex)]
    }

    override suspend fun ofFormerWords(): FormerBackups? {
        if (isBroken) throw IllegalStateException("fictive")
        return former
    }

    override suspend fun delete(former: FormerBackups): Boolean {
        if (!isKeeping) this.former = null
        return !isKeeping
    }

    companion object {
        val WRITTEN_AT = Instant.parse("2026-07-14T18:30:00Z")
    }
}
