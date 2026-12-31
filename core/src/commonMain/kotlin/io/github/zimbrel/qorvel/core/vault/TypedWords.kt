package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.RecoveryCode

/** Why what was typed is no recovery code. It names a place or a number, never what was typed. */
sealed interface WordsFault {
    data class WrongCount(val count: Int) : WordsFault

    /** The word at [position], from 1, is not in the list. */
    data class UnknownWord(val position: Int) : WordsFault

    /** Every word exists, but they do not go together: one was taken for another, or two are swapped. */
    data object WrongChecksum : WordsFault
}

/** What is wrong with them; null for 24 words that go together. */
internal fun RecoveryCode.Reading.fault(): WordsFault? = when (this) {
    is RecoveryCode.Reading.Valid -> null
    is RecoveryCode.Reading.WrongWordCount -> WordsFault.WrongCount(count)
    is RecoveryCode.Reading.UnknownWord -> WordsFault.UnknownWord(position)
    RecoveryCode.Reading.WrongChecksum -> WordsFault.WrongChecksum
}

/** The words of a recovery code that start with [typed], in alphabetical order; four letters leave one. None as long as nothing is typed. */
fun wordsStartingWith(typed: String): List<String> = RecoveryCode.complete(typed)

/**
 * The 24 words of a recovery code in [pasted], as a password manager, a note or a list gives them: in capitals or not, with any white space around them, and with
 * or without their numbers. Null for anything else. Whether they go together is for whoever reads the code to tell; nothing of [pasted] is.
 */
fun wordsPasted(pasted: String): List<String>? {
    if (pasted.length > LONGEST_PASTED) return null
    val words = pasted.replace(INVISIBLE, "").lowercase().split(BETWEEN_WORDS).map { it.replace(NUMBER, "") }.filter { it.isNotEmpty() }
    return words.takeIf { it.size == RecoveryCode.WORD_COUNT && it.all(RecoveryCode::isWord) }
}

/** Far more than 24 words with their numbers: a text that is none of a code is not looked at. */
private const val LONGEST_PASTED = 2_000
private val INVISIBLE = Regex("\\p{Cf}")
private val BETWEEN_WORDS = Regex("[\\s\\u0085\\p{Z},;]+")

/** That of a word, against it or apart. */
private val NUMBER = Regex("^\\d{1,2}[.:)]?")
