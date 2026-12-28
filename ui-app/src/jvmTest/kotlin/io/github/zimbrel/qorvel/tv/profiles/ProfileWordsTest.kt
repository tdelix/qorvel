package io.github.zimbrel.qorvel.tv.profiles

import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileWordsTest {

    /** What a reader takes for one letter, however many characters make it. */
    @Test
    fun theFirstLetterStandsForAProfile() {
        val initials = listOf("Léa", "  tim", "élodie", "e\u0301lodie", "\uD83D\uDE00 Nadia", "7e étage", "").map(::profileInitial)
        assertEquals(listOf("L", "T", "É", "E\u0301", "\uD83D\uDE00", "7", ""), initials)
    }
}
