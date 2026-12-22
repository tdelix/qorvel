package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** The states of the list at 360, 600 and 840 dp, at 130 % text and from right to left (`-Pqorvel.recordReferences` writes the captures again). */
@OptIn(ExperimentalComposeUiApi::class)
class ListStatesCaptureTest {
    private fun capture(
        name: String,
        widthDp: Int,
        heightDp: Int = 640,
        fontScale: Float = 1f,
        direction: LayoutDirection = LayoutDirection.Ltr,
        content: @Composable () -> Unit,
    ) {
        val scene = ImageComposeScene(width = widthDp, height = heightDp, density = Density(1f, fontScale)) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                UiAppTheme { Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background)) { content() } }
            }
        }
        val actual = try {
            // The texts, the font and the sign load apart from the first frame: the picture is taken once they have.
            // Until two frames in a row are alike, at most ten seconds.
            var nanos = 0L
            var last = scene.render(nanos).encodeToData(EncodedImageFormat.PNG)!!.bytes
            var stable = 0
            var tries = 0
            while (tries++ < 40 && stable < 4) {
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

    @Test fun noSourceAt360() = capture("no-source-360", 360) { NoSourceScreen({}) }

    @Test fun noSourceAt600() = capture("no-source-600", 600) { NoSourceScreen({}) }

    @Test fun noSourceAt840() = capture("no-source-840", 840) { NoSourceScreen({}) }

    @Test fun preparingAt360() = capture("preparing-360", 360) { PreparingScreen() }

    @Test fun preparingAt840() = capture("preparing-840", 840) { PreparingScreen() }

    @Test fun failedWithoutListAt360() = capture("failed-360", 360) { UpdateFailedScreen({}) }

    @Test fun failedWithoutListAt840() = capture("failed-840", 840) { UpdateFailedScreen({}) }

    @Test fun failedWithAListAt360() = capture("failed-line-360", 360, heightDp = 200) { UpdateFailedLine({}) }

    @Test fun failedWithAListAt600() = capture("failed-line-600", 600, heightDp = 200) { UpdateFailedLine({}) }

    @Test fun noSourceAt130PercentText() = capture("no-source-360-130", 360, fontScale = 1.3f) { NoSourceScreen({}) }

    @Test fun failedAt130PercentText() = capture("failed-360-130", 360, fontScale = 1.3f) { UpdateFailedScreen({}) }

    @Test fun failedLineAt130PercentText() = capture("failed-line-360-130", 360, heightDp = 200, fontScale = 1.3f) { UpdateFailedLine({}) }

    @Test fun noSourceFromRightToLeft() = capture("no-source-360-rtl", 360, direction = LayoutDirection.Rtl) { NoSourceScreen({}) }

    @Test fun failedLineFromRightToLeft() = capture("failed-line-360-rtl", 360, heightDp = 200, direction = LayoutDirection.Rtl) { UpdateFailedLine({}) }

    @Test
    fun aProviderNameKeepsItsPlaceInARightToLeftSentence() = capture("provider-name-rtl", 360, heightDp = 120, direction = LayoutDirection.Rtl) {
        Column {
            val style = TextStyle(color = CadranColors.Text, fontSize = 18.sp, fontFamily = LocalUiAppFont.current)
            BasicText("Stade+ : 20:45", style = style)
            BasicText("${providerName("Stade+")} : 20:45", style = style)
        }
    }
}
