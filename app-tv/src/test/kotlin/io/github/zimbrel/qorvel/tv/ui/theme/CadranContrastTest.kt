package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Secondary text stays readable on every background the user may choose (WCAG AA, 4.5:1). */
class CadranContrastTest {

    @Test
    fun ratioFollowsTheWcagFormula() {
        assertEquals(21.0, contrastRatio(Color.White, Color.Black), 0.01)
        assertEquals(1.0, contrastRatio(CadranColors.Night, CadranColors.Night), 0.0001)
        assertEquals(contrastRatio(Color.White, Color.Black), contrastRatio(Color.Black, Color.White), 0.0001)
    }

    @Test
    fun secondaryTextOnEveryBackgroundIsAtLeastFourAndAHalf() {
        CadranBackground.entries.forEach { background ->
            val ratio = contrastRatio(CadranColors.TextSecondary, background.color)
            assertTrue("$background: $ratio", ratio >= 4.5)
        }
    }

    /** What a line of a list says, under the remote or not. */
    @Test
    fun theTextsOfALineAreReadableWhateverItsMark() {
        val surfaces = CadranBackground.entries.map { it.color } + CadranColors.SurfaceSelected + CadranColors.SurfaceActive
        listOf(CadranColors.Text, CadranColors.TextSecondary, CadranColors.TagText, CadranColors.OnAir, CadranColors.DefaultAccent).forEach { text ->
            surfaces.forEach { surface ->
                val ratio = contrastRatio(text, surface)
                assertTrue("$text on $surface: $ratio", ratio >= 4.5)
            }
        }
    }

    /** The title on the selected programme of the guide, its past included, whatever the accent. */
    @Test
    fun theTitleOfTheSelectedProgrammeReadsOnEveryAccent() {
        (ACCENTS + (0 until 360 step 5).map(::freeAccent)).map(::readableAccent).forEach { accent ->
            listOf(accent, CadranColors.SelectedElapsed.compositeOver(accent)).forEach { block ->
                val ratio = contrastRatio(CadranColors.OnAccent, block)
                assertTrue("$ratio on $accent", ratio >= 4.5)
            }
        }
    }

    @Test
    fun theTitlesOfTheProgrammesReadOnTheirTones() {
        listOf(
            CadranColors.TagText to CadranColors.ProgrammePast, CadranColors.Text to CadranColors.ProgrammeToCome, CadranColors.Text to CadranColors.ProgrammeToComeSelectedLine,
            CadranColors.Text to CadranColors.ProgrammeOnAir, CadranColors.Text to CadranColors.ProgrammeElapsed,
        ).forEach { (text, tone) -> assertTrue("$text on $tone", contrastRatio(text, tone) >= 4.5) }
    }

    /** Whatever the logo of a channel is drawn in: 3:1, as WCAG asks of what is not text. */
    @Test
    fun aWhiteLogoAndABlackOneBothShowInTheDial() = listOf(Color.White, Color.Black).forEach { logo ->
        val ratio = contrastRatio(logo, CadranColors.DialLogoFace)
        assertTrue("$logo: $ratio", ratio >= 3)
    }
}
