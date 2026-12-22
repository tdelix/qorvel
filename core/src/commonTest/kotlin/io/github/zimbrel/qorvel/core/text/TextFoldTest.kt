package io.github.zimbrel.qorvel.core.text

import kotlin.test.Test
import kotlin.test.assertEquals

class TextFoldTest {

    @Test
    fun caseAndLatinAccentsAreFolded() {
        mapOf(
            "Fußball" to "fussball",
            "SÉRIES Ô Ÿ" to "series o y",
            "Œuvre Ærø" to "oeuvre aero",
            "ČT Łódź ŞTV ğ" to "ct lodz stv g",
            "Россия 1" to "россия 1",
        ).forEach { (text, folded) -> assertEquals(folded, text.folded()) }
    }

    /** An accent written as a character of its own (Unicode NFD), and the dot `İ` leaves in lower case. */
    @Test
    fun aCombiningAccentIsDropped() {
        assertEquals("cine", "Ciné".folded())
        assertEquals("सोनी", "सोनी".folded(), "a vowel sign is no accent")
        assertEquals("हिन्दू", "हिन्दू".folded(), "a vowel sign is no accent")
        assertEquals("istanbul", "İstanbul".folded())
    }
}
