package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb

/** The accents to choose from, the original one first. */
val ACCENTS: List<Color> = listOf(
    CadranColors.DefaultAccent, Color(0xFFE07A3F), Color(0xFFE5484D), Color(0xFFD6457A), Color(0xFF9B6EF3), Color(0xFF5B7CFA),
    Color(0xFF3FA7E0), Color(0xFF2FB5A3), Color(0xFF3FBF8F), Color(0xFF8FBF3F), Color(0xFFC9C9C9),
)

/** The accent of the [hue] chosen freely, in degrees. */
fun freeAccent(hue: Int): Color = Color.hsl(hue.toFloat(), saturation = 0.65f, lightness = 0.58f)

/** What a viewer chose for its screens. The accent is kept as it was chosen: [drawnAccent] is the one that shows. */
data class ChosenColors(val accent: Color = CadranColors.DefaultAccent, val background: CadranBackground = CadranBackground.DEFAULT) {
    val drawnAccent: Color get() = readableAccent(accent)

    /** [accent] as it is stored, null for the original one. */
    val accentCode: String? get() = if (accent == CadranColors.DefaultAccent) null else "#" + (accent.toArgb() and 0xFFFFFF).toString(16).padStart(6, '0')

    /** [background] as it is stored, null for the original one. */
    val backgroundCode: String? get() = background.takeIf { it != CadranBackground.DEFAULT }?.code

    companion object {
        /** Those stored as [accent] and [background]; the original one in the place of what cannot be read. */
        fun of(accent: String?, background: String?) = ChosenColors(
            accent?.let { ACCENT.matchEntire(it) }?.let { Color(0xFF000000 or it.groupValues[1].toLong(16)) } ?: CadranColors.DefaultAccent,
            CadranBackground.entries.firstOrNull { it.code == background } ?: CadranBackground.DEFAULT,
        )

        private val ACCENT = Regex("#([0-9a-f]{6})")
    }
}

/**
 * [accent], lightened by no more than it takes for a text to be read in it on every background and under the remote (WCAG AA, 4.5:1). What
 * is written on it, in the colour of the darkest of them, then is too.
 */
fun readableAccent(accent: Color): Color =
    (sequenceOf(accent) + (1..50).asSequence().map { lerp(accent, Color.White, it / 50f) }).first { light -> READ_ON.all { contrastRatio(light, it) >= READABLE } }

private val READ_ON = CadranBackground.entries.map { it.color } + CadranColors.SurfaceActive
private const val READABLE = 4.5
