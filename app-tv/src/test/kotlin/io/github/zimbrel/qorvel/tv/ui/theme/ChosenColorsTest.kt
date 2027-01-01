package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The colours a viewer chooses: readable, whichever they are, and the same once stored. */
class ChosenColorsTest {

    /** In the order they are offered. */
    @Test
    fun theElevenAccents() {
        val codes = listOf("d9a441", "e07a3f", "e5484d", "d6457a", "9b6ef3", "5b7cfa", "3fa7e0", "2fb5a3", "3fbf8f", "8fbf3f", "c9c9c9")
        assertEquals(codes.map { Color(0xFF000000 or it.toLong(16)) }, ACCENTS)
        assertEquals(CadranColors.DefaultAccent, ACCENTS.first())
    }

    /** 4.5:1, for the smallest texts: in the accent on every background and under the remote, and on the accent. */
    @Test
    fun everyAccentIsReadableOnEveryBackground() {
        val surfaces = CadranBackground.entries.map { it.color } +
            listOf(CadranColors.SurfaceActive, CadranColors.SurfaceSelected, CadranColors.Surface, CadranColors.Banner, CadranColors.DialFace)
        (ACCENTS + (0 until 360).map(::freeAccent)).forEach { chosen ->
            val drawn = ChosenColors(chosen).drawnAccent
            surfaces.forEach { surface -> contrastRatio(drawn, surface).let { assertTrue("$chosen on $surface: $it", it >= 4.5) } }
            contrastRatio(CadranColors.OnAccent, drawn).let { assertTrue("on $chosen: $it", it >= 4.5) }
        }
    }

    @Test
    fun anAccentThatIsReadableIsDrawnAsItWasChosen() {
        listOf(CadranColors.DefaultAccent, ACCENTS[1], ACCENTS.last(), freeAccent(120)).forEach { assertEquals(it, ChosenColors(it).drawnAccent) }
    }

    /** Pure blue would end almost white: it stays a blue. */
    @Test
    fun anAccentMadeLighterKeepsItsHue() {
        val drawn = ChosenColors(freeAccent(240)).drawnAccent
        assertTrue("$drawn", drawn.blue > drawn.red + 0.15f && drawn.blue > drawn.green + 0.15f)
    }

    @Test
    fun theColoursAreTheSameOnceStored() {
        val all = (ACCENTS + (0 until 360).map(::freeAccent)).map(::ChosenColors) + CadranBackground.entries.map { ChosenColors(background = it) }
        all.forEach { assertEquals(it, ChosenColors.of(it.accentCode, it.backgroundCode)) }
        assertEquals("#5b7cfa" to "ink", ChosenColors(ACCENTS[5], CadranBackground.INK).let { it.accentCode to it.backgroundCode })
        assertEquals("nothing for the original ones", null to null, ChosenColors().let { it.accentCode to it.backgroundCode })
    }

    /** By another version of the app, above all. */
    @Test
    fun whatCannotBeReadIsTheOriginalOne() {
        assertEquals(ChosenColors(), ChosenColors.of("blue", "marble"))
        assertEquals(ChosenColors(), ChosenColors.of("#12345", ""))
        assertEquals(ChosenColors(background = CadranBackground.INK), ChosenColors.of("#GG0000", "ink"))
    }
}
