package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemBorder
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemColors
import org.junit.Test

/** The Cadran tokens and the shared components, which no render level changes. */
class ThemeScreenshotTest : ScreenshotTest() {

    @Test
    fun colours() = screenshot("theme-colours") {
        QorvelTheme {
            Board {
                val scheme = MaterialTheme.colorScheme
                Swatches(
                    "primary" to scheme.primary,
                    "onPrimary" to scheme.onPrimary,
                    "background" to scheme.background,
                    "onBackground" to scheme.onBackground,
                    "surface" to scheme.surface,
                    "onSurface" to scheme.onSurface,
                )
                Swatches(
                    "surfaceVariant" to scheme.surfaceVariant,
                    "onSurfaceVariant" to scheme.onSurfaceVariant,
                    "border" to scheme.border,
                    "borderVariant" to scheme.borderVariant,
                )
                Swatches(*CadranBackground.entries.map { it.name to it.color }.toTypedArray())
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    listOf(
                        RoundedCornerShape(CadranRadius.BannerStart, CadranRadius.BannerEnd, CadranRadius.BannerEnd, CadranRadius.BannerStart),
                        RoundedCornerShape(CadranRadius.Card),
                        RoundedCornerShape(CadranRadius.RowMin),
                        RoundedCornerShape(CadranRadius.RowMax),
                    ).forEach { shape ->
                        Box(
                            Modifier.size(180.dp, 140.dp).background(scheme.surface, shape)
                                .border(1.dp, scheme.borderVariant, shape),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun typography() = screenshot("theme-typography") {
        QorvelTheme {
            Board {
                with(MaterialTheme.typography) {
                    listOf(
                        displayLarge, displayMedium, displaySmall, headlineLarge, headlineMedium, headlineSmall, titleLarge,
                        titleMedium, titleSmall, bodyLarge, bodyMedium, bodySmall, labelLarge, labelMedium, labelSmall,
                    )
                }.forEach { Text(SAMPLE, color = CadranColors.Text, style = it, maxLines = 1) }
            }
        }
    }

    @Test
    fun componentsWithAFocusedButton() = screenshot("theme-components") {
        QorvelTheme { Board { Components(focusedItem = false) } }
    }

    @Test
    fun componentsWithAFocusedItemInAnotherAccentAndBackground() = screenshot("theme-components-ink") {
        QorvelTheme(accent = Color(0xFF5B7CFA), background = CadranBackground.INK) { Board { Components(focusedItem = true) } }
    }

    @Composable
    private fun Board(content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) { content() }
    }

    @Composable
    private fun Swatches(vararg colours: Pair<String, Color>) {
        Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            colours.forEach { (name, colour) ->
                Column(Modifier.width(130.dp)) {
                    Box(Modifier.size(130.dp, 56.dp).background(colour).border(1.dp, CadranColors.HairlineStrong))
                    Text(name, color = CadranColors.Text, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    /** Buttons and list items at rest, selected, and one of them under the focus. */
    @Composable
    private fun Components(focusedItem: Boolean) {
        val focus = remember { FocusRequester() }
        fun focusedIf(focused: Boolean) = if (focused) Modifier.focusRequester(focus) else Modifier
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Button({}, focusedIf(!focusedItem), colors = cadranButtonColors()) { Text(SAMPLE) }
            Button({}, colors = cadranButtonColors()) { Text(SAMPLE) }
        }
        Column(Modifier.width(400.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("focused", "selected", "other").forEach { item ->
                ListItem(
                    selected = item == "selected",
                    onClick = {},
                    headlineContent = { Text(SAMPLE) },
                    modifier = focusedIf(focusedItem && item == "focused"),
                    colors = cadranListItemColors(),
                    border = cadranListItemBorder(),
                )
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }

    private companion object {
        /** Accents, the Latin Extended subset and figures, that the tabular ones keep aligned. */
        const val SAMPLE = "Éléphant łőš 0123456789"
    }
}
