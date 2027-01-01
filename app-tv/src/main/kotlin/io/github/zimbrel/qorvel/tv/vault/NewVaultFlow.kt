package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.core.vault.wordsStartingWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the making of a vault stands. */
internal sealed interface NewVaultStep {
    /** What there is to know before any word shows. [wereShown]: words were, that are worth nothing now. */
    data class Before(val wereShown: Boolean = false) : NewVaultStep

    /** The word at [place], from 1. */
    data class Word(val place: Int) : NewVaultStep

    /**
     * Some of the words are typed back.
     *
     * @param asked their places, from 1.
     * @param given those that were chosen, in that order.
     * @param letters the start of the next one.
     * @param wasWrong the ones before were not the right ones.
     */
    class Check(val asked: List<Int>, val given: List<String> = emptyList(), val letters: String = "", val wasWrong: Boolean = false) : NewVaultStep {
        /** The place of the word to type now; that of the last one while they are looked at. */
        val place: Int get() = asked[given.size.coerceAtMost(asked.lastIndex)]

        /** Never the words. */
        override fun toString(): String = "Check(hidden)"
    }

    /** The way out was asked for while there are words: one key too many is not to make what is on the paper worth nothing. [place]: the word to go on from. */
    data class Leaving(val place: Int) : NewVaultStep

    /** Nothing could be made. */
    data object Failed : NewVaultStep

    data object Made : NewVaultStep
}

/**
 * The making of a vault, one [step] after the other. Its words are in memory alone, from [show] until [close].
 *
 * @param prepare null when no vault can be made here.
 * @param kept gets what the words give once the vault is made, if they were not left meanwhile; null where it goes on no storage from here.
 */
@Stable
internal class NewVaultFlow(private val scope: CoroutineScope, private val prepare: suspend () -> ShownWords?, private val kept: KeptKeys? = null, private val onMade: () -> Unit) {
    var step: NewVaultStep by mutableStateOf(NewVaultStep.Before())
        private set

    private var shown: ShownWords? = null
    private var isBusy = false
    private var wereShown = false

    /** Words were shown, and no vault came of them: those on the paper open nothing. */
    val areShownInVain: Boolean get() = (step is NewVaultStep.Before || step == NewVaultStep.Failed) && wereShown

    /** The words were left meanwhile: what comes of them is closed as it comes. */
    private var round = 0

    val count: Int get() = shown?.words?.size ?: 0

    fun wordAt(place: Int): String = shown?.words?.getOrNull(place - 1).orEmpty()

    /** New words, from the first one on. */
    fun show() = busy {
        val at = round
        // Words that are made have to be closed, even with nobody left to show them to.
        val words = withContext(NonCancellable) { prepare() }
        if (at != round || !scope.isActive) {
            words?.close()
        } else {
            shown = words
            if (words != null) wereShown = true
            step = if (words == null) NewVaultStep.Failed else NewVaultStep.Word(1)
        }
    }

    fun next() {
        val at = step as? NewVaultStep.Word ?: return
        step = if (at.place < count) NewVaultStep.Word(at.place + 1) else check()
    }

    /** To the words again, from the first one. */
    fun showAgain() = checking { toTheWords(1) }

    /** Others are asked for then: those of now would only be looked at. */
    private fun toTheWords(place: Int) {
        shown?.askOthers()
        step = NewVaultStep.Word(place)
    }

    /** One more letter, unless no word goes on with it. */
    fun type(letter: Char) = checking { if (wordsStartingWith(it.letters + letter).isNotEmpty()) step = it.with(letters = it.letters + letter) }

    /** The last letter, or the last word once there is none. */
    fun erase() = checking { if (it.letters.isNotEmpty()) step = it.with(letters = it.letters.dropLast(1)) else dropLast(it) }

    /** [word] is the one asked for, as far as the user knows; the last one has them all looked at. */
    fun choose(word: String) = checking {
        val given = it.given + word
        step = it.with(given = given)
        if (given.size == it.asked.size) confirm(given)
    }

    private fun confirm(given: List<String>) = busy {
        val words = shown ?: return@busy
        val at = round
        val outcome = words.confirm(given)
        when {
            // It is made whether or not anybody still looks at the words.
            outcome == WordsCheck.MADE -> {
                if (at == round) kept?.keep(words.takeKeys())
                step = NewVaultStep.Made
                close()
                onMade()
            }
            at != round -> Unit
            outcome == WordsCheck.WRONG -> step = check(wasWrong = true)
            else -> {
                step = NewVaultStep.Failed
                close()
            }
        }
    }

    /** One step back; false when there is none, and the screen is to be left. */
    fun back(): Boolean {
        when (val at = step) {
            is NewVaultStep.Word -> step = if (at.place > 1) NewVaultStep.Word(at.place - 1) else NewVaultStep.Leaving(1)
            is NewVaultStep.Check -> when {
                isBusy -> Unit
                at.letters.isNotEmpty() -> step = at.with(letters = "")
                at.given.isNotEmpty() -> dropLast(at)
                else -> toTheWords(count)
            }
            is NewVaultStep.Leaving -> stay()
            is NewVaultStep.Before, NewVaultStep.Failed, NewVaultStep.Made -> return false
        }
        return true
    }

    /** The way out was asked for at once, past every step back. False without words to lose: the screen is to be left. */
    fun askToLeave(): Boolean {
        when (val at = step) {
            is NewVaultStep.Word -> step = NewVaultStep.Leaving(at.place)
            // What was typed is being looked at: the vault may be made already.
            is NewVaultStep.Check -> if (!isBusy) {
                shown?.askOthers()
                step = NewVaultStep.Leaving(count)
            }
            is NewVaultStep.Leaving -> Unit
            is NewVaultStep.Before, NewVaultStep.Failed, NewVaultStep.Made -> return false
        }
        return true
    }

    /** On with the same words, from the one that was left. */
    fun stay() {
        (step as? NewVaultStep.Leaving)?.let { step = NewVaultStep.Word(it.place) }
    }

    /** Whoever comes back to the app may be somebody else: the words are gone, others come if a vault is asked for again. */
    fun restart() {
        close()
        if (step is NewVaultStep.Word || step is NewVaultStep.Check || step is NewVaultStep.Leaving) step = NewVaultStep.Before(wereShown = true)
    }

    /** The device has a vault from elsewhere: no other is made. What was typed back is let be until it is looked at, as that vault may be the one it makes. */
    fun giveWay() {
        if (!isBusy || step !is NewVaultStep.Check) restart()
    }

    /** Has the words forgotten. */
    fun close() {
        round++
        shown?.close()
        shown = null
    }

    private fun check(wasWrong: Boolean = false) = NewVaultStep.Check(shown?.asked.orEmpty(), wasWrong = wasWrong)

    private fun dropLast(at: NewVaultStep.Check) {
        step = at.with(given = at.given.dropLast(1))
    }

    /** What was wrong is told until something is typed. */
    private fun NewVaultStep.Check.with(given: List<String> = this.given, letters: String = "") = NewVaultStep.Check(asked, given, letters)

    private fun checking(act: (NewVaultStep.Check) -> Unit) {
        if (!isBusy) (step as? NewVaultStep.Check)?.let(act)
    }

    private fun busy(act: suspend () -> Unit) {
        if (isBusy) return
        isBusy = true
        val at = round
        scope.launch {
            try {
                act()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The storage is full, for one. What it says is not told: it is about secrets.
                if (at == round) {
                    step = NewVaultStep.Failed
                    close()
                }
            } finally {
                isBusy = false
            }
        }
    }
}
