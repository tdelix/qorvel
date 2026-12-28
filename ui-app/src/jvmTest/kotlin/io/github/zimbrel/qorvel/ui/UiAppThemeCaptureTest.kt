package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** The theme drawn on the JVM, compared with its reference capture (`-Pqorvel.recordReferences` writes it again). */
@OptIn(ExperimentalComposeUiApi::class)
class UiAppThemeCaptureTest {
    @Composable
    private fun Swatches() {
        val colors = LocalUiAppColors.current
        Box(Modifier.fillMaxSize().background(colors.background)) {
            Row {
                listOf(colors.accent, CadranColors.Text, CadranColors.Surface, CadranColors.SurfaceActive, CadranColors.OnAir).forEach {
                    Box(Modifier.size(32.dp).background(it))
                }
            }
        }
    }

    private fun render(chosen: ChosenColors): ByteArray {
        val scene = ImageComposeScene(width = 200, height = 80, density = Density(1f)) { UiAppTheme(chosen) { Swatches() } }
        try {
            return scene.render().encodeToData(EncodedImageFormat.PNG)!!.bytes
        } finally {
            scene.close()
        }
    }

    private fun check(name: String, chosen: ChosenColors) {
        val actual = render(chosen)
        val file = File(System.getProperty("qorvel.references"), "$name.png")
        if (System.getProperty("qorvel.record").toBoolean()) {
            file.parentFile.mkdirs()
            file.writeBytes(actual)
        }
        assertTrue(file.exists(), "no reference ${file.name}: record it with -Pqorvel.recordReferences")
        val expected = Image.makeFromEncoded(file.readBytes())
        val got = Image.makeFromEncoded(actual)
        assertEquals(expected.width to expected.height, got.width to got.height)
        assertTrue(
            expected.encodeToData(EncodedImageFormat.PNG)!!.bytes.contentEquals(actual) || pixelsEqual(expected, got),
            "${file.name} differs from the reference",
        )
    }

    private fun pixelsEqual(a: Image, b: Image): Boolean {
        val ba = org.jetbrains.skia.Bitmap.makeFromImage(a)
        val bb = org.jetbrains.skia.Bitmap.makeFromImage(b)
        return ba.readPixels()?.contentEquals(bb.readPixels()) == true
    }

    @Test
    fun theOriginalColours() = check("theme-original", ChosenColors())

    @Test
    fun aChosenAccentAndBackground() = check("theme-chosen", ChosenColors(Color(0xFF5B7CFA), CadranBackground.BLACK))
}
