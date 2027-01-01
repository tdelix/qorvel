package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.archivo_bold
import io.github.zimbrel.qorvel.resources.archivo_extrabold
import io.github.zimbrel.qorvel.resources.archivo_regular
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import org.jetbrains.compose.resources.Font

/** What the shared screens read of the theme: the colours the viewer chose and the font. */
@Immutable
data class UiAppColors(val accent: Color, val background: Color, val chosen: ChosenColors)

val LocalUiAppColors = compositionLocalOf { UiAppColors(CadranColors.DefaultAccent, CadranBackground.DEFAULT.color, ChosenColors()) }

/** Archivo, with Android 7 in mind: static weights only. */
val LocalUiAppFont = compositionLocalOf<FontFamily> { FontFamily.Default }

/** Theme of the shared screens, the Cadran tokens in the colours [chosen] by the viewer, the original ones by default. */
@Composable
fun UiAppTheme(chosen: ChosenColors = ChosenColors(), content: @Composable () -> Unit) {
    val colors = remember(chosen) { UiAppColors(chosen.drawnAccent, chosen.background.color, chosen) }
    val archivo = FontFamily(
        Font(Res.font.archivo_regular, FontWeight.Normal),
        Font(Res.font.archivo_bold, FontWeight.Bold),
        Font(Res.font.archivo_extrabold, FontWeight.ExtraBold),
    )
    CompositionLocalProvider(LocalUiAppColors provides colors, LocalUiAppFont provides archivo, content = content)
}
