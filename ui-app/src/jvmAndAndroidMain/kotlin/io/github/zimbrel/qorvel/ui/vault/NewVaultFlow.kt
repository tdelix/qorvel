package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.vault.CopyableWords
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.vault.KeptKeys
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the making of a vault stands. */
internal sealed interface NewVaultStep {
    /** What there is to know before any word shows. [wereShown]: words were, that are worth nothing now. */
    data class Before(val wereShown: Boolean = false) : NewVaultStep

    /** All the words, in their order. */
    data object Words : NewVaultStep

    /** The way out was asked for while there are words: one touch too many is not to make what was kept worth nothing. */
    data object Leaving : NewVaultStep

    /** Nothing could be made. */
    data object Failed : NewVaultStep

    data object Made : NewVaultStep
}

/** What came of the copy of the words. */
internal enum class Copy { NONE, DONE, REFUSED }

/**
 * The making of a vault, one [step] after the other. Its words are in memory alone, from [show] until [close]; the user copies them or writes them down, and types
 * none back.
 *
 * @param prepare null when no vault can be made here.
 * @param kept gets what the words give once the vault is made, if they were not left meanwhile; null where it goes on no storage from here.
 * @param copied takes the words to the clipboard, null where there is none.
 * @param elapsed as [KeptKeys] has it.
 */
@Stable
internal class NewVaultFlow(
    private val scope: CoroutineScope, private val prepare: suspend () -> CopyableWords?, private val kept: KeptKeys? = null, private val copied: CopiedWords? = null,
    private val elapsed: () -> Duration = { Duration.ZERO }, private val onMade: () -> Unit,
) {
    var step: NewVaultStep by mutableStateOf(NewVaultStep.Before())
        private set

    /** Whether its pages are over that of the vault. */
    var isOpen by mutableStateOf(false)
        private set
    var copy by mutableStateOf(Copy.NONE)
        private set
    val mayCopy: Boolean get() = copied != null

    private var shown: CopyableWords? by mutableStateOf(null)
    private var isBusy = false

    /** Whether the vault is being made of the words that show. */
    var isMaking by mutableStateOf(false)
        private set
    private var end = Duration.ZERO
    private var ending: Job? = null

    /** The words were left meanwhile: what comes of them is closed as it comes. */
    private var round = 0

    /** The 24 of them, none once they are gone. */
    val words: List<String> get() = shown?.words.orEmpty()

    fun open() {
        if (step == NewVaultStep.Failed) step = NewVaultStep.Before()
        isOpen = true
    }

    /** Out of its pages: what was shown is worth nothing any more. */
    fun leave() {
        restart()
        isOpen = false
    }

    /** The app was closed by a former launch while words were shown. */
    fun tellLost() {
        if (step == NewVaultStep.Before()) step = NewVaultStep.Before(wereShown = true)
    }

    /** New words, all of them. */
    fun show() = busy {
        val at = round
        // Words that are made have to be closed, even with nobody left to show them to.
        val words = withContext(NonCancellable) { prepare() }
        if (at != round || !scope.isActive) {
            words?.close()
        } else {
            shown = words
            copy = Copy.NONE
            step = if (words == null) NewVaultStep.Failed else NewVaultStep.Words
            if (words != null) endLater()
        }
    }

    private fun endLater() {
        end = elapsed() + LONGEST
        ending = scope.launch {
            // In short waits: they may stand still while the device sleeps, unlike the time.
            while (elapsed() < end || isMaking) delay(KeptKeys.LOOK_EVERY)
            ending = null
            restart()
        }
    }

    /** Words that showed for too long are gone, whoever looks at them, unless a vault is being made of them. */
    fun forgetIfOver() {
        if (shown != null && !isMaking && elapsed() >= end) restart()
    }

    /** The words to the clipboard, in their order, with a space between them. */
    fun copy() {
        val clipboard = copied ?: return
        if (step != NewVaultStep.Words || shown == null) return
        val at = round
        val text = words.joinToString(" ")
        clipboard.copy(text) { isDone ->
            if (at == round) copy = if (isDone) Copy.DONE else Copy.REFUSED else if (step != NewVaultStep.Made && !isMaking) clipboard.forget()
        }
    }

    /** The user has them all: the vault is made. */
    fun confirm() {
        if (step == NewVaultStep.Words) busy {
            val words = shown ?: return@busy
            val at = round
            isMaking = true
            val outcome = try {
                words.confirmKept()
            } finally {
                isMaking = false
            }
            when {
                // It is made whether or not anybody still looks at the words.
                outcome == WordsCheck.MADE -> {
                    if (at == round) kept?.keep(words.takeKeys())
                    step = NewVaultStep.Made
                    isOpen = false
                    // The copy stays for its time: whoever says that the words are kept may be about to paste them.
                    close()
                    onMade()
                }
                at != round -> giveUp()
                else -> fail()
            }
        }
    }

    /** One step back; false when there is none, and the screen is to be left. */
    fun back(): Boolean {
        when (step) {
            // What is being made is all or nothing.
            NewVaultStep.Words -> if (!isBusy) step = NewVaultStep.Leaving
            NewVaultStep.Leaving -> stay()
            is NewVaultStep.Before, NewVaultStep.Failed, NewVaultStep.Made -> return false
        }
        return true
    }

    /** On with the same words. */
    fun stay() {
        if (step == NewVaultStep.Leaving) step = NewVaultStep.Words
    }

    /** Asks before the page is left with words on it; false when nothing is lost by leaving it. */
    fun asksToLeave(): Boolean {
        if (step == NewVaultStep.Words && !isBusy) step = NewVaultStep.Leaving
        return step == NewVaultStep.Leaving
    }

    /**
     * The words are gone, others come if a vault is asked for again. While one is being made of them, its end says whether they are worth anything: neither the step
     * nor the copy, which may be all there is of them, changes before.
     */
    fun restart() {
        close()
        if (!isMaking) giveUp()
    }

    private fun giveUp() {
        if (step != NewVaultStep.Words && step != NewVaultStep.Leaving) return
        copied?.forget()
        step = NewVaultStep.Before(wereShown = true)
    }

    /** Has the words forgotten. */
    fun close() {
        round++
        shown?.close()
        shown = null
        copy = Copy.NONE
        ending?.cancel()
        ending = null
    }

    private fun fail() {
        step = NewVaultStep.Failed
        copied?.forget()
        close()
    }

    private fun busy(act: suspend () -> Unit) {
        if (isBusy) return
        isBusy = true
        val at = round
        scope.launch {
            try {
                act()
            } catch (e: CancellationException) {
                if (at != round) giveUp()
                throw e
            } catch (_: Exception) {
                // The storage is full, for one. What it says is not told: it is about secrets.
                if (at == round) fail() else giveUp()
            } finally {
                isBusy = false
            }
        }
    }

    companion object {
        /** From the time the words show, whether or not the app is left meanwhile. */
        val LONGEST = 30.minutes
    }
}
