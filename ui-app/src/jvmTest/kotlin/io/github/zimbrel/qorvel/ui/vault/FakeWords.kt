package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import kotlinx.coroutines.CompletableDeferred

/** Words that open nothing, and make a vault that is not there. */
internal class FakeWords : ShownWords {
    override var words: List<String> = FakeStorages.WORDS
        private set
    override var asked: List<Int> = listOf(2, 9, 17)
        private set
    var isClosed = false
        private set
    var typed: List<String>? = null
        private set

    /** Has what is typed wait for it. */
    var gate: CompletableDeferred<Unit>? = null

    override fun askOthers() {
        asked = asked.map { it % words.size + 1 }
    }

    override suspend fun confirm(typed: List<String>): WordsCheck {
        this.typed = typed
        gate?.await()
        if (typed == asked.map { FakeStorages.WORDS[it - 1] }) return WordsCheck.MADE
        askOthers()
        return WordsCheck.WRONG
    }

    override fun close() {
        isClosed = true
        words = emptyList()
    }
}
