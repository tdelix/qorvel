package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.settings.ProfileBackground

/*
 * Tokens of Cadran, the visual theme of the app. It is designed at 1920x1080 px and a 1080p TV is
 * 960x540 dp: sizes are the design's pixels halved.
 */

/** Colours of the theme. The accent and the background are the user's (theme parameters); these are the defaults. */
object CadranColors {
    val Night = Color(0xFF0B1524)
    val DefaultAccent = Color(0xFFD9A441)
    /** Text drawn on the accent. */
    val OnAccent = Color(0xFF0B1524)
    val Text = Color(0xFFF3EAD7)
    val TextSecondary = Color(0xFF93A3B8)
    val Surface = Color(0xFF0F1D31)
    val SurfaceActive = Color(0xFF16263D)

    /** Under what is selected in a column the remote has left. */
    val SurfaceSelected = Color(0xFF111F33)
    val Hairline = Color(0xFF24344B)
    val HairlineStrong = Color(0xFF2C3D55)

    /** Says that a programme is on air. */
    val OnAir = Color(0xFFF0686C)

    // The programmes of the guide, blocks without edge told apart by their tone; what is past of the one on air is lighter.
    val ProgrammePast = Color(0xFF0E1A2B)
    val ProgrammeToCome = Color(0xFF132238)
    val ProgrammeToComeSelectedLine = Color(0xFF1A2C46)
    val ProgrammeOnAir = Color(0xFF1B2F4B)
    val ProgrammeElapsed = Color(0xFF2D4A70)

    /** Over the accent, on what is past of the selected programme. */
    val SelectedElapsed = Color.White.copy(alpha = 0.28f)

    // The live banner, its dial and its tags.
    val Banner = Color(0xFF0C1828)
    val DialFace = Color(0xFF0A1422)

    /** Under any logo in the dial, between light and dark: a white one and a black one both show on it. */
    val DialLogoFace = Color(0xFF5A6D88)
    val TagBorder = Color(0xFF3A4D68)
    val TagText = Color(0xFFC9D2DE)
}

/** The four backgrounds the user may choose, in the order the settings show them; [code] is what is stored. */
enum class CadranBackground(kept: ProfileBackground) {
    NIGHT(ProfileBackground.NIGHT),
    SLATE(ProfileBackground.SLATE),
    BLACK(ProfileBackground.BLACK),
    INK(ProfileBackground.INK),
    ;

    val code: String = kept.code
    val color: Color = Color(0xFF000000 or kept.rgb.toLong())

    companion object {
        val DEFAULT = NIGHT
    }
}

/** Type scale, in sp: ranges each screen picks from. */
object CadranType {
    data class Range(val minSp: Float, val maxSp: Float)

    val ProgramTitle = Range(29f, 40f)
    val ScreenTitle = Range(22f, 24f)
    val Row = Range(11f, 13f)
    val Metadata = Range(9.5f, 10.5f)
}

/** Corner radii. The live banner is designed with 140 px on its start, 28 px on its end. */
object CadranRadius {
    val BannerStart = 70.dp
    val BannerEnd = 14.dp
    val Card = 9.dp
    val RowMin = 5.dp
    val RowMax = 6.dp
}

/** WCAG contrast ratio between two opaque colours, from 1 to 21. */
fun contrastRatio(foreground: Color, background: Color): Double {
    val a = foreground.luminance() + 0.05
    val b = background.luminance() + 0.05
    return maxOf(a, b).toDouble() / minOf(a, b).toDouble()
}
