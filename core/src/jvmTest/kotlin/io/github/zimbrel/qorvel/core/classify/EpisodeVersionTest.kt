package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals

class EpisodeVersionTest {

    @Test
    fun theLanguageIsReadWhereAProviderWritesIt() {
        for ((title, mark) in listOf(
            "Alpha - S01E02 - Le retour VF" to "VF",
            "Alpha S01E02 vostfr" to "VOSTFR",
            "Alpha.S01E02.VOST-FR.1080p" to "VOSTFR",
            "Alpha S01E02 TRUEFRENCH" to "TRUEFRENCH",
            "Le retour [FR]" to "FR",
            "|EN| The Return" to "EN",
            "FR - Alpha S01E02" to "FR",
            // What is said of the episode, not of the series.
            "FR - Alpha S01E02 VOSTFR" to "VOSTFR",
            "Le retour MULTI" to "MULTI",
        )) assertEquals(mark, EpisodeVersion.of(title).mark, title)
    }

    @Test
    fun aWordOfTheTitleIsNoLanguage() {
        for (title in listOf("The French Kiss", "THE FRENCH KISS", "En route", "Un vf", "Multi", "Es-tu là", "DE L’AUTRE CÔTÉ", "Alpha - S01E02", "")) assertEquals(null, EpisodeVersion.of(title).mark, title)
    }

    @Test
    fun theTitleIsTheSameWithoutItsVersionNorItsPlace() {
        fun same(one: String, other: String) = EpisodeVersion.of(one).isTitledAs(EpisodeVersion.of(other))
        assertEquals(true, same("Alpha - S01E02 - Le retour VF", "Alpha S1 E2 Le retour (VOSTFR)"))
        assertEquals(true, same("S01E02 VF", "S01E02 VOSTFR"))
        assertEquals(true, same("Le retour", "[VOSTFR] Le retour"))
        assertEquals(false, same("Alpha S01E02 VF", "Alpha S01E03 VOSTFR"))
        assertEquals(false, same("Le retour VF", "Le départ VF"))
        assertEquals(false, same("VF", "VOSTFR"))
        assertEquals(false, same("", ""))
    }

    @Test
    fun oneLanguageHasSeveralNames() {
        fun speaks(one: String, other: String) = EpisodeVersion.of(one).speaksAs(EpisodeVersion.of(other))
        assertEquals(true, speaks("Un VFF", "Deux FRENCH"))
        assertEquals(true, speaks("Un VO", "Deux VOSTFR"))
        assertEquals(false, speaks("Un VF", "Deux VOSTFR"))
        assertEquals(false, speaks("Un", "Deux"))
    }
}
