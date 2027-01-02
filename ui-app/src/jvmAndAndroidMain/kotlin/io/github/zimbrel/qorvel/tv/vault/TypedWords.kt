package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.vault.wordsStartingWith
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_failed
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** Something to say, [text] with [with] in it. */
data class Said(val text: StringResource, val with: String = "", val isFault: Boolean = true)

/** What a screen of the backups is at: one thing at a time, and what came of the last one in [said]. */
@Stable
class BackupWork(private val scope: CoroutineScope) {
    var isBusy by mutableStateOf(false)
        private set
    var said: List<Said> by mutableStateOf(emptyList())

    /** How many ran to their end: what they may have changed is to be looked at again. */
    var ended by mutableIntStateOf(0)
        private set

    private var next: (() -> Unit)? = null
    private var running: Job? = null

    /** The last one that took too long for the one that was to come. */
    private var givenUp: Job? = null

    /** Which one is waited for. */
    private var turn = 0

    /**
     * Leaves out [act] while another one runs, unless it [isToCome] after that one, whose [said] then stays; that one is given up once [patience] is over, if there
     * is one, and says [ifGivenUp] then. [onFailed] is for what stopped it unforeseen.
     */
    fun start(isToCome: Boolean = false, patience: Duration? = null, onFailed: () -> Unit = {}, ifGivenUp: Said? = null, act: suspend () -> List<Said>) {
        if (isBusy) {
            if (isToCome) next = { launch(said, onFailed, ifGivenUp, act) }
            if (isToCome && patience != null) giveUpAfter(patience)
        } else {
            launch(emptyList(), onFailed, ifGivenUp, act)
        }
    }

    /** Gives up what runs, which says nothing then. */
    fun stop() {
        next = null
        running?.cancel()
    }

    /** Waits no more for what runs, which goes on: nothing is told of it. */
    fun leave() {
        next = null
        turn++
        isBusy = false
    }

    private fun giveUpAfter(patience: Duration) {
        val slow = running
        scope.launch {
            delay(patience)
            givenUp = slow
            slow?.cancel()
        }
    }

    private fun launch(before: List<Said>, onFailed: () -> Unit, ifGivenUp: Said?, act: suspend () -> List<Said>) {
        isBusy = true
        said = before
        val own = ++turn
        running = scope.launch {
            try {
                val told = act()
                if (own == turn) said = before + told
            } catch (e: CancellationException) {
                if (own == turn && ifGivenUp != null && givenUp === running) said = before + ifGivenUp
                throw e
            } catch (_: Exception) {
                if (own == turn) {
                    // The storage is full, for one. What it says is not told: it is about secrets.
                    said = before + Said(Res.string.vault_backup_failed)
                    onFailed()
                }
            } finally {
                if (own == turn) {
                    isBusy = false
                    ended++
                    next?.also { next = null }?.invoke()
                }
            }
        }
    }
}

/** The 24 words of a recovery code as they are typed: in memory alone, until [clear]. */
@Stable
class TypedWords {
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

    /** [all] of them at once, in place of what there was. */
    fun replace(all: List<String>) {
        require(all.size == COUNT) { "not a whole code" }
        given = all
        letters = ""
        corrected = null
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
sealed interface Opening {
    /** The words do not go together: one of them has to be corrected. */
    data object WrongWords : Opening

    /** They stay, for another file, but for those that are [not the right ones any more][isForOtherWords]. */
    data class Refused(val why: StringResource, val isForOtherWords: Boolean = false) : Opening

    /** The words are not needed any more. */
    data class Opened(val said: List<Said> = emptyList()) : Opening
}
