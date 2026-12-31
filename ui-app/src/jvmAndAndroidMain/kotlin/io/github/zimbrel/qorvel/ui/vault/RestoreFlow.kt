package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.wordsPasted
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_failed
import io.github.zimbrel.qorvel.resources.vault_folder_none
import io.github.zimbrel.qorvel.resources.vault_folder_refused
import io.github.zimbrel.qorvel.resources.vault_words_forgotten
import io.github.zimbrel.qorvel.resources.vault_words_not_pasted
import io.github.zimbrel.qorvel.tv.vault.BackupWork
import io.github.zimbrel.qorvel.tv.vault.DevicePlaces
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.FoundVault
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.tv.vault.Said
import io.github.zimbrel.qorvel.tv.vault.TypedWords
import io.github.zimbrel.qorvel.tv.vault.Untold
import io.github.zimbrel.qorvel.tv.vault.asRefusal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** The folder [name], where the vault was taken back from, may take the backups as well: they go to [now] otherwise. */
internal data class FolderToKeep(val name: String, val now: BackupPlace)

/**
 * The taking back of a vault: a backup, its 24 words, the devices that keep their place in it, then whether the backups go where that one was.
 *
 * @param isImport whether there is a vault here, which takes what a backup of its own has: that is over with the words, and [restores] says what came of it by [Opening.Opened].
 * @param untold what came of an import whose page was left before its end, for whoever opens it next.
 */
@Stable
internal class RestoreFlow(private val scope: CoroutineScope, val restores: Restores, val isImport: Boolean = false, private val untold: Untold = Untold(), private val onRestored: () -> Unit) {
    val work = BackupWork(scope)
    val words = TypedWords()
    val places = DevicePlaces()

    var isShown by mutableStateOf(false)
        private set

    /** It is for a device that cannot read its own vault any more, and leaves it: the user is told before anything is written. */
    var isInPlace by mutableStateOf(false)
        private set

    /** The folder that is read, null until it is known. */
    var place: BackupPlace? by mutableStateOf(null)
        private set

    /** As [BackupFlow.isElsewhere]. */
    var isElsewhere by mutableStateOf(false)
        private set

    /** The backups there, null until they are read, and when they cannot be. */
    var files: List<BackupFile>? by mutableStateOf(null)
        private set

    /** The one that was chosen among them. */
    var file: BackupFile? by mutableStateOf(null)
        private set

    /** What was read, to look at before anything is written. */
    var found: FoundVault? by mutableStateOf(null)
        private set
    var isRestoring by mutableStateOf(false)
        private set

    /** What a backup has is being taken into the vault that is here: its end is to be known. */
    var isImporting by mutableStateOf(false)
        private set

    /** What came of the last thing that was asked, here or from a page that was left meanwhile. */
    val said: List<Said> get() = work.said + untold.said

    /** The way out was asked for while there are words to lose. */
    var isLeaving by mutableStateOf(false)
        private set

    /** What is asked once the vault is back; null when there is nothing to ask, or once it is answered. */
    var toKeep: FolderToKeep? by mutableStateOf(null)
        private set

    /** It was left meanwhile: a vault that comes afterwards is closed as it comes. */
    private var round = 0

    fun show(isInPlace: Boolean) {
        this.isInPlace = isInPlace
        isShown = true
        untold.said = emptyList()
        // What was left before may run still.
        work.start(isToCome = true, PATIENCE) { look() }
    }

    private suspend fun look(): List<Said> {
        files = null
        place = null
        isElsewhere = !restores.isOwn()
        files = restores.files()
        place = restores.place()
        return emptyList()
    }

    /** [folder] is what the picker gave: null when nothing was chosen, or when there is no picker. */
    fun chooseFolder(folder: String?) {
        // The picker may be another app: that the words were forgotten is still to be read.
        val forgotten = work.said.filter { it.text == Res.string.vault_words_forgotten }
        // Nothing is to be done, so that what runs goes on.
        if (folder == null) return work.start { forgotten + Said(Res.string.vault_folder_none) }
        work.start(isToCome = true, PATIENCE) {
            restores.choose(folder)
            forgotten + look()
        }
    }

    fun useOwnFolder() = work.start(isToCome = true, PATIENCE) {
        restores.useOwn()
        look()
    }

    fun choose(chosen: BackupFile) {
        if (work.isBusy) return
        work.said = emptyList()
        file = chosen
        // Those that opened no other one.
        if (words.isComplete) attempt()
    }

    /** As [io.github.zimbrel.qorvel.tv.vault.StorageFlow.paste]. */
    fun paste(pasted: String) {
        if (work.isBusy || file == null || found != null) return
        val all = wordsPasted(pasted)
        if (all == null) {
            work.said = listOf(Said(Res.string.vault_words_not_pasted))
            return
        }
        words.replace(all)
        attempt()
    }

    fun choose(word: String) {
        if (work.isBusy) return
        work.said = emptyList()
        val isFirstTime = words.given.size < TypedWords.COUNT
        words.choose(word)
        // Once they were refused, others may have to be corrected as well.
        if (isFirstTime && words.isComplete) attempt()
    }

    fun attempt() {
        val chosen = file ?: return
        val typed = words.given.joinToString(" ")
        if (work.isBusy) return
        // The words are not to be blamed for a storage that is full: only [Opening.WrongWords] has them looked at.
        if (!isImport) return work.start(onFailed = { file = null }) { read(chosen.name, typed) }
        isImporting = true
        work.start { import(chosen.name, typed) }
    }

    /** To its end, whatever becomes of the page. */
    private suspend fun import(name: String, typed: String): List<Said> {
        val said = try {
            read(name, typed)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            file = null
            listOf(Said(Res.string.vault_backup_failed))
        } finally {
            isImporting = false
        }
        // Nobody looks at this one any more.
        if (!scope.isActive) untold.said = said
        return said
    }

    /** It was read, or something else is asked. */
    fun tellNoMore() {
        work.said = emptyList()
        untold.said = emptyList()
    }

    private suspend fun read(name: String, typed: String): List<Said> {
        val at = round
        // A vault that is read has to be closed, even with nobody left to look at it.
        return when (val reading = withContext(NonCancellable) { restores.read(name, typed) }) {
            is FoundReading.Refused -> when (val why = reading.why) {
                Opening.WrongWords -> if (words.isComplete) emptyList() else listOf(Said(Res.string.vault_words_forgotten))
                is Opening.Refused -> listOf(Said(why.why)).also { if (at == round) file = null }
                is Opening.Opened -> why.said.also {
                    words.clear()
                    file = null
                    isShown = false
                }
            }
            is FoundReading.Found -> {
                // Whoever left it has nothing of it any more, or types other words already.
                if (at != round || !scope.isActive) {
                    reading.vault.close()
                    return listOf(Said(Res.string.vault_words_forgotten))
                }
                words.clear()
                file = null
                places.propose(reading.vault.devices, reading.vault.from, reading.vault.returning, members = reading.vault.members)
                found = reading.vault
                emptyList()
            }
        }
    }

    fun answer(device: VaultDevice, isKept: Boolean) {
        if (!work.isBusy) places.answer(device, isKept)
    }

    fun restore() {
        val vault = found ?: return
        if (work.isBusy) return
        val agreed = places.agreed() ?: return
        val at = round
        work.start(onFailed = { isRestoring = false }) {
            // Looked at before anything is written: nothing is to fail once the vault is back. Until then it may be left.
            val folder = restores.toKeep()?.let { FolderToKeep(it, restores.folders.place()) }
            if (at != round) return@start listOf(Said(Res.string.vault_words_forgotten))
            isRestoring = true
            isLeaving = false
            val why = vault.restore(agreed.without, agreed.confirmed, agreed.along, isInPlace).asRefusal()
            isRestoring = false
            if (why != null) return@start listOf(Said(why))
            toKeep = folder
            forgetVault()
            isShown = false
            onRestored()
            emptyList()
        }
    }

    /** Has the backups go where the vault came from. A folder that does not take them is told, and is asked for again. */
    fun keepFolder() = work.start {
        if (!restores.keep()) return@start listOf(Said(Res.string.vault_folder_refused))
        toKeep = null
        emptyList()
    }

    /** Leaves the backups where they go. */
    fun leaveFolder() {
        // The folder may never answer: it takes nothing from then on.
        work.stop()
        work.leave()
        toKeep = null
        work.said = emptyList()
    }

    /** One step back: out of here from the first one. */
    fun back() {
        when {
            toKeep != null -> leaveFolder()
            isRestoring || isImporting -> Unit
            work.isBusy && file != null -> leaveReading()
            isLeaving -> stay()
            places.leaveQuestion() -> Unit
            // The words that opened it are lost with it: all 24 would have to be typed again.
            found != null -> isLeaving = true
            file != null -> if (!words.back()) file = null
            words.isStarted -> isLeaving = true
            else -> close()
        }
    }

    /** Back to the files, with the words: a vault that comes all the same is closed. */
    private fun leaveReading() {
        round++
        work.leave()
        file = null
    }

    /** On with what was typed. */
    fun stay() {
        isLeaving = false
    }

    /** Whoever comes back to the app may be somebody else. What is being written goes on: it is all or nothing. */
    fun forget() {
        val wasThere = found != null || words.isStarted
        isLeaving = false
        forgetVault()
        words.clear()
        file = null
        if (wasThere && !work.isBusy) work.said = listOf(Said(Res.string.vault_words_forgotten))
    }

    fun close() {
        // What is written is all or nothing, and so is the folder that was said yes to.
        if (!isRestoring && !isImporting && toKeep == null) {
            work.stop()
            work.leave()
        }
        forgetVault()
        words.clear()
        file = null
        work.said = emptyList()
        isLeaving = false
        toKeep = null
        isShown = false
    }

    private fun forgetVault() {
        round++
        found?.close()
        found = null
        places.clear()
    }
}
