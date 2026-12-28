package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** The tokens keep the values the theme was designed with. */
class CadranTokensTest {

    @Test
    fun colorsAreThoseOfThePlan() {
        assertEquals(Color(0xFF0B1524), CadranColors.Night)
        assertEquals(Color(0xFFD9A441), CadranColors.DefaultAccent)
        assertEquals(Color(0xFFF3EAD7), CadranColors.Text)
        assertEquals(Color(0xFF93A3B8), CadranColors.TextSecondary)
        assertEquals(Color(0xFF0F1D31), CadranColors.Surface)
        assertEquals(Color(0xFF16263D), CadranColors.SurfaceActive)
        assertEquals(Color(0xFF24344B), CadranColors.Hairline)
        assertEquals(Color(0xFF2C3D55), CadranColors.HairlineStrong)
        // Text on the accent.
        assertEquals(Color(0xFF0B1524), CadranColors.OnAccent)
    }

    @Test
    fun theFourBackgroundsInTheirOrder() {
        assertEquals(
            listOf(Color(0xFF0B1524), Color(0xFF16191F), Color(0xFF000000), Color(0xFF120F1C)),
            CadranBackground.entries.map { it.color },
        )
        assertEquals(CadranBackground.NIGHT, CadranBackground.DEFAULT)
    }

    @Test
    fun radiiAreTheDesignPixelsHalved() {
        // Designed at 1920x1080 px; a 1080p TV is 960x540 dp.
        assertEquals(70.dp, CadranRadius.BannerStart)
        assertEquals(14.dp, CadranRadius.BannerEnd)
        assertEquals(9.dp, CadranRadius.Card)
        assertEquals(5.dp, CadranRadius.RowMin)
        assertEquals(6.dp, CadranRadius.RowMax)
    }

    @Test
    fun typeScaleIsTheRangesOfThePlanHalved() {
        assertEquals(CadranType.Range(29f, 40f), CadranType.ProgramTitle)
        assertEquals(CadranType.Range(22f, 24f), CadranType.ScreenTitle)
        assertEquals(CadranType.Range(11f, 13f), CadranType.Row)
        assertEquals(CadranType.Range(9.5f, 10.5f), CadranType.Metadata)
    }
}
