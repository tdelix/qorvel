package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.ColorScheme
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.archivo_bold
import io.github.zimbrel.qorvel.resources.archivo_extrabold
import io.github.zimbrel.qorvel.resources.archivo_regular
import org.jetbrains.compose.resources.Font

/** Theme of every screen: the Cadran tokens, Archivo, and the user's accent and background, the original ones by default. */
@Composable
fun QorvelTheme(
    accent: Color = CadranColors.DefaultAccent,
    background: CadranBackground = CadranBackground.DEFAULT,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = cadranColorScheme(accent, background),
        typography = archivoTypography(),
        content = content,
    )
}

/** [QorvelTheme] in the colours [chosen] by the viewer. */
@Composable
fun QorvelTheme(chosen: ChosenColors, content: @Composable () -> Unit) = QorvelTheme(remember(chosen.accent) { chosen.drawnAccent }, chosen.background, content)

/** Slots the Cadran tokens fill; the others keep tv-material's dark values. */
private fun cadranColorScheme(accent: Color, background: CadranBackground): ColorScheme = darkColorScheme(
    primary = accent,
    onPrimary = CadranColors.OnAccent,
    background = background.color,
    onBackground = CadranColors.Text,
    surface = CadranColors.Surface,
    onSurface = CadranColors.Text,
    surfaceVariant = CadranColors.SurfaceActive,
    onSurfaceVariant = CadranColors.TextSecondary,
    border = CadranColors.Hairline,
    borderVariant = CadranColors.HairlineStrong,
)

/**
 * Archivo on every style, tabular figures: titles 800, text 400, labels 700.
 * Sizes stay tv-material's: the Cadran scale is a set of ranges ([CadranType]) each screen picks from.
 */
@Composable
private fun archivoTypography(): Typography {
    val archivo = FontFamily(
        Font(Res.font.archivo_regular, FontWeight.Normal),
        Font(Res.font.archivo_bold, FontWeight.Bold),
        Font(Res.font.archivo_extrabold, FontWeight.ExtraBold),
    )
    fun TextStyle.archivo(weight: FontWeight) = copy(fontFamily = archivo, fontWeight = weight, fontFeatureSettings = "tnum")
    val title = FontWeight.ExtraBold
    val text = FontWeight.Normal
    val label = FontWeight.Bold
    return with(Typography()) {
        copy(
            displayLarge = displayLarge.archivo(title),
            displayMedium = displayMedium.archivo(title),
            displaySmall = displaySmall.archivo(title),
            headlineLarge = headlineLarge.archivo(title),
            headlineMedium = headlineMedium.archivo(title),
            headlineSmall = headlineSmall.archivo(title),
            titleLarge = titleLarge.archivo(title),
            titleMedium = titleMedium.archivo(title),
            titleSmall = titleSmall.archivo(title),
            bodyLarge = bodyLarge.archivo(text),
            bodyMedium = bodyMedium.archivo(text),
            bodySmall = bodySmall.archivo(text),
            labelLarge = labelLarge.archivo(label),
            labelMedium = labelMedium.archivo(label),
            labelSmall = labelSmall.archivo(label),
        )
    }
}
