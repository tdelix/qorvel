package io.github.zimbrel.qorvel.tv.vault

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.core.vault.wordsStartingWith
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.resources.vault_backup_failed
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** Something to say, [text] with [with] in it. */
internal data class Said(val text: StringResource, val with: String = "", val isFault: Boolean = true)

/** What a screen of the backups is at: one thing at a time, and what came of the last one in [said]. */
@Stable
internal class BackupWork(private val scope: CoroutineScope) {
    var isBusy by mutableStateOf(false)
        private set
    var said: List<Said> by mutableStateOf(emptyList())

    /** How many ran to their end: what they may have changed is to be looked at again. */
    var ended by mutableIntStateOf(0)
        private set

    private var next: (() -> Unit)? = null
    private var running: Job? = null

    /** Leaves out [act] while another one runs, unless it [isToCome] after that one, whose [said] then stays. [onFailed] is for what stopped it unforeseen. */
    fun start(isToCome: Boolean = false, onFailed: () -> Unit = {}, act: suspend () -> List<Said>) {
        if (isBusy) {
            if (isToCome) next = { launch(said, onFailed, act) }
        } else {
            launch(emptyList(), onFailed, act)
        }
    }

    /** Gives up what runs, which says nothing then. */
    fun stop() {
        next = null
        running?.cancel()
    }

    private fun launch(before: List<Said>, onFailed: () -> Unit, act: suspend () -> List<Said>) {
        isBusy = true
        said = before
        running = scope.launch {
            try {
                said = before + act()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The storage is full, for one. What it says is not told: it is about secrets.
                said = before + Said(Res.string.vault_backup_failed)
                onFailed()
            } finally {
                isBusy = false
                ended++
                next?.also { next = null }?.invoke()
            }
        }
    }
}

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

/** The 24 words of a recovery code as they are typed: in memory alone, until [clear]. */
@Stable
internal class TypedWords {
    var given: List<String> by mutableStateOf(emptyList())
        private set

    /** The start of the one that is being typed. */
    var letters by mutableStateOf("")
        private set
    private var corrected: Int? by mutableStateOf(null)

    /** The place of the one to type, from 1. */
    val place: Int get() = corrected ?: (given.size + 1).coerceAtMost(COUNT)

    /** There are 24, and none is being typed again. */
    val isComplete: Boolean get() = corrected == null && given.size == COUNT

    /** There is something to lose. */
    val isStarted: Boolean get() = given.isNotEmpty() || letters.isNotEmpty()

    fun isGiven(place: Int): Boolean = place <= given.size && place != corrected

    /** One more letter, unless no word goes on with it. */
    fun type(letter: Char) {
        if (wordsStartingWith(letters + letter).isNotEmpty()) letters += letter
    }

    fun choose(word: String) {
        if (isComplete) return
        given = corrected?.let { place -> given.toMutableList().also { it[place - 1] = word } } ?: (given + word)
        corrected = null
        letters = ""
    }

    /** Has the word at [place] typed again. */
    fun correct(place: Int) {
        if (isComplete) corrected = place
    }

    /** The last letter, or else what [back] undoes. */
    fun erase() {
        if (letters.isNotEmpty()) letters = letters.dropLast(1) else back()
    }

    /** Undoes what was typed last; false when there is nothing to undo. */
    fun back(): Boolean {
        when {
            letters.isNotEmpty() -> letters = ""
            corrected != null -> corrected = null
            isComplete || given.isEmpty() -> return false
            else -> given = given.dropLast(1)
        }
        return true
    }

    fun clear() {
        given = emptyList()
        letters = ""
        corrected = null
    }

    /** Never the words. */
    override fun toString(): String = "TypedWords(hidden)"

    companion object {
        const val COUNT = 24
    }
}

/** What came of a file and of the words typed for it. */
internal sealed interface Opening {
    /** The words do not go together: one of them has to be corrected. */
    data object WrongWords : Opening

    /** They stay, for another file, but for those that are [not the right ones any more][isForOtherWords]. */
    data class Refused(val why: StringResource, val isForOtherWords: Boolean = false) : Opening

    /** The words are not needed any more. */
    data class Opened(val said: List<Said> = emptyList()) : Opening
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
