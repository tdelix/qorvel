package io.github.zimbrel.qorvel.tv.screenshot

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.R
import org.junit.Test
import java.io.File

/**
 * The banner of the TV home screen and the launcher icon in the shapes devices cut it to: round, squircle, square. At the
 * size a launcher draws it and at 48 dp, the smallest an old box shows; the themed icon and the images of Android 7.
 */
class LogoScreenshotTest : ScreenshotTest() {

    /** The drawables are those the launcher reads, whatever the configuration of a screen: read past the composition. */
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun theBanner() = screenshot("logo-banner") {
        Column(
            Modifier.fillMaxSize().background(WALL).padding(40.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Picture(R.drawable.banner, Modifier.size(320.dp, 180.dp))
            // A row of apps on the home screen of a TV.
            Picture(R.drawable.banner, Modifier.size(160.dp, 90.dp))
        }
    }

    @Test
    fun theIconInEveryShape() = screenshot("logo-icons") {
        Column(
            Modifier.fillMaxSize().background(WALL).padding(40.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            listOf(96.dp, 48.dp).forEach { size ->
                Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                    Mask.entries.forEach { AdaptiveIcon(it, size) }
                    Mask.entries.forEach { AdaptiveIcon(it, size, themed = true) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                // The images of Android 7 and 7.1, at 48 dp.
                Picture(R.mipmap.ic_launcher, Modifier.size(48.dp), sdkImage = true)
                Picture(R.mipmap.ic_launcher_round, Modifier.size(48.dp), sdkImage = true)
            }
        }
    }

    /** A drawable of the app at the size of [modifier]. [sdkImage]: the image of the densities, not the adaptive icon. */
    @Composable
    private fun Picture(id: Int, modifier: Modifier, sdkImage: Boolean = false) {
        val drawable = if (sdkImage) legacy(id) else checkNotNull(context.getDrawable(id))
        Canvas(modifier) { drawNative { canvas, width, height -> drawable.setBounds(0, 0, width, height); drawable.draw(canvas) } }
    }

    /**
     * The image of the density folder, which Android 7 shows: from the sources, the adaptive icon hiding it on the version
     * the screenshots are drawn with. The tests run in the project directory.
     */
    private fun legacy(id: Int): Drawable {
        val resources = context.resources
        val file = File("src/main/res/mipmap-xhdpi/${resources.getResourceEntryName(id)}.png")
        return BitmapDrawable(resources, file.inputStream().use(BitmapFactory::decodeStream))
    }

    /**
     * The icon as a launcher cuts it: the layers are 108 dp for the 72 shown, a quarter of the shown size past each side.
     * [themed]: the single-colour layer, tinted as Android 13 does on a light wallpaper.
     */
    @Composable
    private fun AdaptiveIcon(mask: Mask, size: Dp, themed: Boolean = false) {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val layers = if (themed) {
            listOf(
                ColorDrawable(THEMED_BACKGROUND),
                checkNotNull(icon.monochrome).mutate().apply { setTint(THEMED_SIGN) },
            )
        } else {
            listOf(checkNotNull(icon.background), checkNotNull(icon.foreground))
        }
        Canvas(Modifier.size(size)) {
            drawNative { canvas, width, _ ->
                canvas.save()
                canvas.clipPath(mask.path(width.toFloat()))
                val past = width / 4
                layers.forEach { it.setBounds(-past, -past, width + past, width + past); it.draw(canvas) }
                canvas.restore()
            }
        }
    }

    private fun DrawScope.drawNative(block: (android.graphics.Canvas, Int, Int) -> Unit) =
        drawIntoCanvas { block(it.nativeCanvas, size.width.toInt(), size.height.toInt()) }

    /** The shapes launchers cut the icon to, on its shown square of [side]. */
    private enum class Mask {
        ROUND, SQUIRCLE, SQUARE;

        fun path(side: Float): Path = Path().apply {
            when (this@Mask) {
                ROUND -> addCircle(side / 2, side / 2, side / 2, Path.Direction.CW)
                SQUIRCLE -> {
                    // The squircle of the Pixel launchers, on a 100 x 100 grid.
                    val k = side / 100
                    moveTo(50 * k, 0f)
                    cubicTo(10 * k, 0f, 0f, 10 * k, 0f, 50 * k)
                    cubicTo(0f, 90 * k, 10 * k, 100 * k, 50 * k, 100 * k)
                    cubicTo(90 * k, 100 * k, 100 * k, 90 * k, 100 * k, 50 * k)
                    cubicTo(100 * k, 10 * k, 90 * k, 0f, 50 * k, 0f)
                    close()
                }
                SQUARE -> addRoundRect(0f, 0f, side, side, side * 0.08f, side * 0.08f, Path.Direction.CW)
            }
        }
    }

    private companion object {
        /** A plain wallpaper that shows the edge of each shape. */
        val WALL = Color(0xFF8A94A3)
        const val THEMED_BACKGROUND = 0xFFD3E3FD.toInt()
        const val THEMED_SIGN = 0xFF0B1D3A.toInt()
    }
}
