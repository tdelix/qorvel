package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals

class EpisodeTitlesTest {

    @Test
    fun whatTheScreenSaysAlreadyIsNotShownAgain() {
        for ((delivered, shown) in listOf(
            "Alpha - S01E02 - The Return" to "The Return",
            "FR - Alpha (2020) S1 E2: Le retour" to "Le retour",
            "Alpha 1x02 The Return" to "The Return",
            "S01E02" to "",
            "Alpha - S01E02" to "",
            "Alpha.s01e02." to "",
            "FR - Alpha (2020) - S01E02" to "",
            "Alpha (S01E02)" to "",
        )) assertEquals(shown, EpisodeTitles.shown(delivered, series = "FR - Alpha"), delivered)
    }

    @Test
    fun anyOtherTitleStaysAsItIsButForItsLabel() {
        for ((delivered, shown) in listOf(
            "Pilot (S01E01)" to "Pilot",
            "Pilot (S01E01) VF" to "Pilot VF",
            "[1x01] Pilot" to "Pilot",
            "Titre - S01E02" to "Titre",
            "Alpha - S01E02 - The Return (Part 1)" to "The Return (Part 1)",
            "The Return" to "The Return",
            "|FR| Le retour" to "Le retour",
            "Episode 12" to "Episode 12",
            "Area 51x9000" to "Area 51x9000",
            "R2S1E2D" to "R2S1E2D",
            "" to "",
        )) assertEquals(shown, EpisodeTitles.shown(delivered, series = "FR - Alpha"), delivered)
    }
}
