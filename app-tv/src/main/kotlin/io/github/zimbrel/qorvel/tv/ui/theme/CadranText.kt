package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme

/** A title of the screens over the picture, at the size each takes from [CadranType]. */
@Composable
internal fun cadranTitle(size: TextUnit): TextStyle =
    MaterialTheme.typography.titleLarge.copy(fontSize = size, lineHeight = 1.12.em, letterSpacing = 0.sp, lineHeightStyle = WHOLE_LINE)

/** Their other texts. */
@Composable
internal fun cadranText(size: TextUnit): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(fontSize = size, lineHeight = 1.5.em, letterSpacing = 0.sp, lineHeightStyle = WHOLE_LINE)

/** What the keys do, at the foot of a screen: at [HELP_SIZE], in a line no higher than at the smallest size of the screens. */
@Composable
internal fun helpText(): TextStyle = cadranText(HELP_SIZE).copy(lineHeight = 1.3.em)

/** The one size of what the keys do, whatever the screen. */
internal val HELP_SIZE = 11.5.sp

/**
 * Draws [content] with the text size of the device up to [MAX_FONT_SCALE]: beyond, the texts would leave what is drawn around
 * them. [content] is given what its heights are to be multiplied by.
 */
@Composable
internal fun WithBoundedText(content: @Composable (heightScale: Float) -> Unit) {
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceAtMost(MAX_FONT_SCALE)
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) { content(fontScale.coerceAtLeast(1f)) }
}

/** Whole lines: the room above the first and under the last counts. */
private val WHOLE_LINE = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

internal const val MAX_FONT_SCALE = 1.3f
