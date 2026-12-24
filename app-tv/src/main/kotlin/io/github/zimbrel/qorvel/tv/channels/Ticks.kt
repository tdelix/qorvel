package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.selection_themes_ticked
import io.github.zimbrel.qorvel.resources.selection_ticked
import io.github.zimbrel.qorvel.resources.selection_unticked
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** How a line stands among what is ticked: [isWhole], or a country folded with [themes] of its themes ticked. */
@Immutable
internal data class Tick(val isWhole: Boolean, val themes: Int = 0) {
    companion object {
        val ALL = Tick(isWhole = true)
        val NONE = Tick(isWhole = false)

        fun of(themes: Int) = if (themes == 0) NONE else Tick(isWhole = false, themes)
    }
}

/** What to read aloud of it. */
@Composable
internal fun tickSpoken(tick: Tick): String = when {
    tick.isWhole -> stringResource(Res.string.selection_ticked)
    tick.themes > 0 -> pluralStringResource(Res.plurals.selection_themes_ticked, tick.themes, LocalFormats.current.number(tick.themes))
    else -> stringResource(Res.string.selection_unticked)
}

/** Says whether the line is ticked; nothing outside the mode. */
internal fun Modifier.ticked(state: String?): Modifier = if (state == null) this else semantics { stateDescription = state }

/** A box, ticked, with a bar for a country some themes of which are, or empty, in [color]; the tick itself in [mark]. */
@Composable
internal fun TickBox(tick: Tick, color: Color, modifier: Modifier = Modifier, mark: Color = CadranColors.Surface) = Spacer(
    modifier.size(TICK_SIZE).drawBehind {
        val stroke = 1.5.dp.toPx()
        val corner = CornerRadius(2.dp.toPx())
        if (tick.isWhole) {
            drawRoundRect(color, cornerRadius = corner)
            val check = Path().apply {
                moveTo(size.width * 0.22f, size.height * 0.52f)
                lineTo(size.width * 0.42f, size.height * 0.72f)
                lineTo(size.width * 0.78f, size.height * 0.3f)
            }
            drawPath(check, mark, style = Stroke(stroke, cap = StrokeCap.Round))
        } else {
            drawRoundRect(color, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), corner, Stroke(stroke))
            if (tick.themes > 0) drawLine(color, Offset(size.width * 0.28f, size.height / 2), Offset(size.width * 0.72f, size.height / 2), stroke, StrokeCap.Round)
        }
    },
)

internal val TICK_SIZE = 11.dp
