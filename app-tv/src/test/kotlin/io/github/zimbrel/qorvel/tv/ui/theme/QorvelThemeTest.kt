package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.ColorScheme
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The accent and the background are theme parameters, read by the whole tree.
 * Hosted by a ComponentActivity built by Robolectric: app-tv has no ui-test-manifest.
 */
@RunWith(RobolectricTestRunner::class)
class QorvelThemeTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun show(content: @Composable () -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent(content = content)
    }

    private var colors: ColorScheme? = null
    private var typography: Typography? = null

    @Composable
    private fun Nested() {
        colors = MaterialTheme.colorScheme
        typography = MaterialTheme.typography
    }

    @Test
    fun defaultsAreBrassOnNight() {
        show { QorvelTheme { Nested() } }
        compose.waitForIdle()
        val scheme = checkNotNull(colors)
        assertEquals(CadranColors.DefaultAccent, scheme.primary)
        assertEquals(CadranColors.OnAccent, scheme.onPrimary)
        assertEquals(CadranColors.Night, scheme.background)
        assertEquals(CadranColors.Text, scheme.onBackground)
        assertEquals(CadranColors.Surface, scheme.surface)
        assertEquals(CadranColors.Text, scheme.onSurface)
        assertEquals(CadranColors.SurfaceActive, scheme.surfaceVariant)
        assertEquals(CadranColors.TextSecondary, scheme.onSurfaceVariant)
        assertEquals(CadranColors.Hairline, scheme.border)
        assertEquals(CadranColors.HairlineStrong, scheme.borderVariant)
    }

    @Test
    fun theChosenAccentAndBackgroundReachTheTree() {
        val blue = Color(0xFF5B7CFA)
        show { QorvelTheme(accent = blue, background = CadranBackground.INK) { Nested() } }
        compose.waitForIdle()
        val scheme = checkNotNull(colors)
        assertEquals(blue, scheme.primary)
        assertEquals(Color(0xFF120F1C), scheme.background)
    }

    @Test
    fun typographyIsArchivoWithTabularFigures() {
        show { QorvelTheme { Nested() } }
        compose.waitForIdle()
        val type = checkNotNull(typography)
        val styles = listOf(
            type.displayLarge, type.displayMedium, type.displaySmall,
            type.headlineLarge, type.headlineMedium, type.headlineSmall,
            type.titleLarge, type.titleMedium, type.titleSmall,
            type.bodyLarge, type.bodyMedium, type.bodySmall,
            type.labelLarge, type.labelMedium, type.labelSmall,
        )
        val archivo = styles.first().fontFamily
        assertNotNull(archivo)
        assertNotEquals(FontFamily.Default, archivo)
        // The three static Archivo weights the APK ships, nothing else.
        val fonts = (archivo as FontListFontFamily).fonts
        assertEquals(listOf(400, 700, 800), fonts.map { it.weight.weight })
        styles.forEach { style ->
            assertEquals(archivo, style.fontFamily)
            assertEquals("tnum", style.fontFeatureSettings)
        }
        // Titles 800, text 400 and 700.
        listOf(type.displayLarge, type.headlineMedium, type.titleLarge, type.titleSmall)
            .forEach { assertEquals(FontWeight.ExtraBold, it.fontWeight) }
        listOf(type.bodyLarge, type.bodySmall).forEach { assertEquals(FontWeight.Normal, it.fontWeight) }
        listOf(type.labelLarge, type.labelSmall).forEach { assertEquals(FontWeight.Bold, it.fontWeight) }
    }
}
