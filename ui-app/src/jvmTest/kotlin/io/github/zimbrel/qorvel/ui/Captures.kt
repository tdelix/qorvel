package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Draws [content] in the theme at [widthDp] and compares it with the reference [name] (`-Pqorvel.recordReferences` writes it again). */
@OptIn(ExperimentalComposeUiApi::class)
internal fun capture(
    name: String,
    widthDp: Int,
    heightDp: Int = 640,
    fontScale: Float = 1f,
    direction: LayoutDirection = LayoutDirection.Ltr,
    content: @Composable () -> Unit,
) {
        val formats = UiFormats()
        val scene = ImageComposeScene(width = widthDp, height = heightDp, density = Density(1f, fontScale)) {
            // Those of the test: the ones by default are made once, in the language of the first test of all.
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalUiFormats provides formats) {
                UiAppTheme { Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background)) { content() } }
            }
        }
        val actual = try {
            // The texts, the font and the sign load apart from the first frame: the picture is taken once they have.
            // Until four frames in a row are alike, two seconds at least (what is read of a programme comes after its sheet), ten at most.
            var nanos = 0L
            var last = scene.render(nanos).encodeToData(EncodedImageFormat.PNG)!!.bytes
            var stable = 0
            var tries = 0
            while (tries++ < 40 && (stable < 4 || tries <= 8)) {
                Thread.sleep(250)
                nanos += 250_000_000
                val now = scene.render(nanos).encodeToData(EncodedImageFormat.PNG)!!.bytes
                stable = if (now.contentEquals(last)) stable + 1 else 0
                last = now
            }
            last
        } finally {
            scene.close()
        }
        val file = File(System.getProperty("qorvel.references"), "$name.png")
        if (System.getProperty("qorvel.record").toBoolean()) {
            file.parentFile.mkdirs()
            file.writeBytes(actual)
        }
        assertTrue(file.exists(), "no reference ${file.name}: record it with -Pqorvel.recordReferences")
        val expected = Image.makeFromEncoded(file.readBytes())
        val got = Image.makeFromEncoded(actual)
        assertEquals(expected.width to expected.height, got.width to got.height)
        val a = Bitmap.makeFromImage(expected).readPixels()!!
        val b = Bitmap.makeFromImage(got).readPixels()!!
        val different = a.indices.count { a[it] != b[it] }
        val worst = a.indices.maxOf { kotlin.math.abs((a[it].toInt() and 0xFF) - (b[it].toInt() and 0xFF)) }
        assertTrue(different == 0, "${file.name} differs from the reference: $different bytes of ${a.size}, by $worst at most")
    }
