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
