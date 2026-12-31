package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import kotlinx.coroutines.CompletableDeferred

/** 24 words that open nothing, the places asked for being [asks], one after the other. */
internal class FakeWords(private val made: WordsCheck = WordsCheck.MADE, private vararg val asks: List<Int> = arrayOf(listOf(3, 11, 24))) : ShownWords {
    var isBroken = false

    /** Has what is typed back wait for it. */
    var gate: CompletableDeferred<Unit>? = null
    var isClosed = false
        private set
    val keys = FakeKeys()
    private var isMade = false
    var tried = 0
        private set

    override val words get() = if (isClosed) emptyList() else WORDS
    override val asked get() = asks[tried.coerceAtMost(asks.lastIndex)]

    override fun askOthers() {
        tried++
    }

    override suspend fun confirm(typed: List<String>): WordsCheck {
        gate?.await()
        if (isBroken) throw IllegalStateException("fictive")
        val expected = asked.map { WORDS[it - 1] }
        return if (typed == expected) made.also { isMade = it == WordsCheck.MADE } else WordsCheck.WRONG.also { tried++ }
    }

    override fun takeKeys(): FreshKeys? = keys.takeIf { isMade }

    override fun close() {
        isClosed = true
    }

    companion object {
        val WORDS = ("orange card window abandon zoo river lemon pencil castle music garden silver " +
            "bridge copper winter planet rabbit ticket velvet hammer island jungle kitchen act").split(" ")
    }
}

/** Keys that open nothing. */
internal class FakeKeys : FreshKeys {
    var isClosed = false
        private set

    override fun close() {
        isClosed = true
    }
}
