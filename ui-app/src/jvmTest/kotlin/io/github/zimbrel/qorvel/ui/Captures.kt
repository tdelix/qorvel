package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalCursorBlinkEnabled
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skiko.MainUIDispatcher

/** On the thread Compose tells of the changes of the states from: drawn on another one, a change told meanwhile could be lost, and a part of the screen with it. */
private fun <T> onUiThread(block: () -> T): T {
    var result: Result<T>? = null
    SwingUtilities.invokeAndWait { result = runCatching(block) }
    return result!!.getOrThrow()
}

/** Draws [content] in the theme at [widthDp] and compares it with the reference [name] (`-Pqorvel.recordReferences` writes it again), once [stillFor] pictures in a row are alike. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun capture(
    name: String,
    widthDp: Int,
    heightDp: Int = 640,
    fontScale: Float = 1f,
    direction: LayoutDirection = LayoutDirection.Ltr,
    stillFor: Int = 4,
    content: @Composable () -> Unit,
) {
        val formats = UiFormats()
        val scene = onUiThread { ImageComposeScene(widthDp, heightDp, Density(1f, fontScale), MainUIDispatcher) {
            // Those of the test: the ones by default are made once, in the language of the first test of all.
            // The cursor of a field does not blink: it would be there or not as the picture is taken.
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalUiFormats provides formats, LocalCursorBlinkEnabled provides false) {
                UiAppTheme { Box(Modifier.fillMaxSize().background(LocalUiAppColors.current.background)) { content() } }
            }
        } }
        val actual = try {
            // The texts, the font and the sign load apart from the first frame: the picture is taken once they have.
            // Until two frames in a row are alike, at most ten seconds.
            var nanos = 0L
            var last = onUiThread { scene.png(nanos) }
            var stable = 0
            var tries = 0
            while (tries++ < 40 && stable < stillFor) {
                Thread.sleep(250)
                nanos += 250_000_000
                val now = onUiThread { scene.png(nanos) }
                stable = if (now.contentEquals(last)) stable + 1 else 0
                last = now
            }
            last
        } finally {
            onUiThread { scene.close() }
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

/** The next picture of the scene. What it holds outside the heap is given back at once: the collector, that sees next to nothing of it, would leave it to pile up. */
internal fun ImageComposeScene.png(nanos: Long = 0): ByteArray {
    val image = render(nanos)
    try {
        val data = checkNotNull(image.encodeToData(EncodedImageFormat.PNG))
        try {
            return data.bytes
        } finally {
            data.close()
        }
    } finally {
        image.close()
    }
}
