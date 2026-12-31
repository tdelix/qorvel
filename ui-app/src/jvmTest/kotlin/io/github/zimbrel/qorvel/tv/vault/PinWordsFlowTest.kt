package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt
import io.github.zimbrel.qorvel.core.vault.WordsForPinState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_removed
import io.github.zimbrel.qorvel.resources.vault_words_not_pasted
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel

/** The words typed for a forgotten PIN, without the screen. They open nothing. */
class PinWordsFlowTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val typed = mutableListOf<String>()
    private var gate: CompletableDeferred<Unit>? = null
    private var end: WordsForPinAttempt = WordsForPinAttempt.Wrong(Duration.ZERO)
    private var given = 0
    private val flow = PinWordsFlow(scope, { typed += it; gate?.await(); end }, { Duration.ZERO }) { given++ }

    @AfterTest
    fun stop() = scope.cancel()

    @Test
    fun theyAreLookedAtOnceAllAreTypedThenWhenAsked() {
        repeat(23) { flow.choose("abandon") }
        assertTrue(typed.isEmpty())
        flow.choose("zoo")
        assertEquals(listOf("abandon ".repeat(23) + "zoo"), typed)
        assertTrue(flow.isWrong)
        // Another one may have to be corrected as well: each time costs a try.
        flow.words.correct(24)
        flow.choose("art")
        assertTrue(flow.isCorrected)
        assertEquals(1, typed.size)
        flow.attempt()
        assertEquals("abandon ".repeat(23) + "art", typed.last())
        assertEquals(0, given)
    }

    @Test
    fun whatIsNot24WordsCostsNoTry() {
        flow.paste("abandon zoo")
        assertEquals(listOf(Res.string.vault_words_not_pasted), flow.work.said.map { it.text })
        assertTrue(typed.isEmpty())
        flow.paste(PASTED)
        assertEquals(listOf(PASTED), typed)
    }

    @Test
    fun backUndoesOneAfterTheOther() {
        repeat(2) { flow.choose("abandon") }
        assertTrue(flow.back())
        assertTrue(flow.back())
        assertFalse(flow.back())
    }

    @Test
    fun aWaitIsToldAndTheWordsStay() {
        end = WordsForPinAttempt.Waiting(4.minutes)
        flow.paste(PASTED)
        assertEquals(4.minutes, flow.wait)
        assertFalse(flow.isWrong, "they were not looked at")
        assertEquals(24, flow.words.given.size)
    }

    @Test
    fun wordsThatAreNotAskedForAnyMoreAreForgotten() {
        end = WordsForPinAttempt.NotAsked(WordsForPinState.REMOVED)
        flow.paste(PASTED)
        assertEquals(listOf(Res.string.pin_forgotten_words_removed), flow.work.said.map { it.text })
        assertTrue(flow.words.given.isEmpty())
    }

    /** Whoever comes back may be the child. */
    @Test
    fun whatIsLeftKeepsNothingAndTellsNothing() {
        val gate = CompletableDeferred<Unit>().also { this.gate = it }
        flow.paste(PASTED)
        assertTrue(flow.work.isBusy)
        flow.close()
        gate.complete(Unit)
        assertTrue(flow.words.given.isEmpty())
        assertFalse(flow.isWrong)
        assertEquals(0, given)
    }

    @Test
    fun nothingWritesTheWords() {
        flow.choose("zoo")
        assertFalse("zoo" in "$flow ${flow.words}")
    }

    private companion object {
        val PASTED = List(24) { "abandon" }.joinToString(" ")
    }
}
