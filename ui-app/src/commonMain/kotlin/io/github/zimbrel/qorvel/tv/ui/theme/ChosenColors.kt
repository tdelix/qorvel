package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import io.github.zimbrel.qorvel.core.settings.ProfileAccents

/** The accents to choose from, the original one first. */
val ACCENTS: List<Color> = ProfileAccents.ALL.map(::colorOf)

/** The accent of the [hue] chosen freely, in degrees. */
fun freeAccent(hue: Int): Color = colorOf(ProfileAccents.ofHue(hue))

/** [code] is `#rrggbb`. */
private fun colorOf(code: String) = Color(0xFF000000 or code.drop(1).toLong(16))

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
