package io.github.zimbrel.qorvel.core.vault

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The 24 words as another app gives them back. They open nothing. */
class WordsPastedTest {
    private val words = ('a'..'z').mapNotNull { wordsStartingWith("$it").firstOrNull() }.let { found -> List(24) { found[it % found.size] } }

    private fun assertRead(pasted: String) = assertEquals(words, wordsPasted(pasted), pasted)

    @Test
    fun theyAreReadHoweverTheyWereKept() {
        assertRead(words.joinToString(" "))
        assertRead("\n  " + words.joinToString("   ") + "\r\n")
        assertRead(words.joinToString("\r\n") { it.replaceFirstChar(Char::uppercase) })
        assertRead(words.joinToString(", ").uppercase())
        assertRead(words.joinToString("\u00a0\u2003"))
        assertRead("\ufeff" + words.joinToString(" ") + "\u200b")
        assertRead(words.withIndex().joinToString("\n") { (index, word) -> "${index + 1}. $word" })
        assertRead(words.withIndex().joinToString(" ") { (index, word) -> "${index + 1}.$word" })
        assertRead(words.withIndex().joinToString("\t") { (index, word) -> "${index + 1}) $word" })
        assertRead(words.withIndex().joinToString("\n") { (index, word) -> "${index + 1} $word" })
    }

    @Test
    fun anythingElseIsNone() {
        assertNull(wordsPasted(""))
        assertNull(wordsPasted("1. 2. 3."))
        assertNull(wordsPasted(words.drop(1).joinToString(" ")))
        assertNull(wordsPasted((words + "zoo").joinToString(" ")))
        assertNull(wordsPasted((words.drop(1) + "fictive").joinToString(" ")))
        assertNull(wordsPasted(words.joinToString("")))
        assertNull(wordsPasted(words.joinToString(" ") + " ".repeat(5_000)))
    }
}
