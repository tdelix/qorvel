package io.github.zimbrel.qorvel.tv.vault

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.resources.vault_backup_no_vault
import io.github.zimbrel.qorvel.resources.vault_file_damaged
import io.github.zimbrel.qorvel.resources.vault_file_not_opened
import io.github.zimbrel.qorvel.resources.vault_file_other_author
import io.github.zimbrel.qorvel.resources.vault_file_other_vault
import io.github.zimbrel.qorvel.resources.vault_file_unknown
import io.github.zimbrel.qorvel.resources.vault_file_unread
import io.github.zimbrel.qorvel.resources.vault_folder_none
import io.github.zimbrel.qorvel.resources.vault_folder_refused
import io.github.zimbrel.qorvel.resources.vault_words_forgotten

/** The folder of the backups and what is in it, as the user changes it. */
@Stable
internal class ShownFolder(private val places: BackupPlaces, private val work: BackupWork) {
    /** Null until it is known. */
    var place: BackupPlace? by mutableStateOf(null)
        private set

    /** Null until they are read, and when they cannot be. */
    var files: List<BackupFile>? by mutableStateOf(null)
        private set

    fun look() = work.start { read() }

    /** [folder] is what the picker of Android gave: null when nothing was chosen, or when there is no picker. */
    fun choose(folder: Uri?) {
        // The picker is another app: words that were kept until then are gone, which is still to be read.
        val forgotten = work.said.filter { it.text == Res.string.vault_words_forgotten }
        work.start(isToCome = true) {
            forgotten + when {
                folder == null -> listOf(Said(Res.string.vault_folder_none))
                places.choose(folder) -> read()
                else -> read() + Said(Res.string.vault_folder_refused)
            }
        }
    }

    fun useOwn() = work.start {
        places.useOwn()
        read()
    }

    private suspend fun read(): List<Said> {
        files = places.files()
        place = places.place()
        return emptyList()
    }
}

/** Why a file was not opened; null for one that was. */
internal fun ImportOutcome?.asRefusal(): Opening? = when (this) {
    ImportOutcome.DONE -> null
    ImportOutcome.WRONG_WORDS -> Opening.WrongWords
    null -> Opening.Refused(Res.string.vault_file_unread)
    ImportOutcome.NO_VAULT -> Opening.Refused(Res.string.vault_backup_no_vault)
    ImportOutcome.CLOCK_REFUSED -> Opening.Refused(Res.string.vault_backup_clock)
    ImportOutcome.NOT_OPENED -> Opening.Refused(Res.string.vault_file_not_opened)
    ImportOutcome.OTHER_VAULT -> Opening.Refused(Res.string.vault_file_other_vault)
    ImportOutcome.UNKNOWN_AUTHOR -> Opening.Refused(Res.string.vault_file_other_author)
    ImportOutcome.UNKNOWN_FORMAT -> Opening.Refused(Res.string.vault_file_unknown)
    ImportOutcome.DAMAGED -> Opening.Refused(Res.string.vault_file_damaged)
}

/** A backup is chosen in [folder], then its 24 words are typed, and [open] says what they give. */
@Stable
internal class BackupOpening(val folder: ShownFolder, val work: BackupWork, private val open: suspend (file: String, words: String) -> Opening) {
    /** Null as long as none is chosen. */
    var file: BackupFile? by mutableStateOf(null)
        private set
    val words = TypedWords()

    /** One of the refused words was typed again since. */
    var isCorrected by mutableStateOf(false)
        private set

    fun choose(chosen: BackupFile) {
        if (work.isBusy) return
        work.said = emptyList()
        file = chosen
        // Those that opened no other one.
        if (words.isComplete) attempt()
    }

    fun choose(word: String) {
        if (work.isBusy) return
        val isFirstTime = words.given.size < TypedWords.COUNT
        words.choose(word)
        // Once they were refused, others may have to be corrected as well.
        if (isFirstTime && words.isComplete) attempt() else isCorrected = !isFirstTime
    }

    fun attempt() {
        val chosen = file ?: return
        val typed = words.given.joinToString(" ")
        if (work.isBusy) return
        isCorrected = false
        // The words are not to be blamed for a storage that is full: only [Opening.WrongWords] has them looked at.
        work.start(onFailed = { file = null }) {
            when (val outcome = open(chosen.name, typed)) {
                Opening.WrongWords -> if (words.isComplete) emptyList() else listOf(Said(Res.string.vault_words_forgotten))
                is Opening.Refused -> {
                    file = null
                    listOf(Said(outcome.why))
                }
                is Opening.Opened -> {
                    words.clear()
                    file = null
                    outcome.said
                }
            }
        }
    }

    /** One step back; false when there is none. */
    fun back(): Boolean {
        if (work.isBusy && file != null) return true
        if (file == null) return false
        if (!words.back()) file = null
        return true
    }

    fun close() {
        words.clear()
        file = null
        work.said = emptyList()
    }

    /** Whoever comes back to the app may be somebody else. */
    fun forget() {
        val wereTyped = words.isStarted
        words.clear()
        file = null
        if (wereTyped && !work.isBusy) work.said = listOf(Said(Res.string.vault_words_forgotten))
    }
}
