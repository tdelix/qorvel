package io.github.zimbrel.qorvel.tv

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The icon and the banner the launcher shows. Drawn by the launcher, outside the app: their colours are the brand's,
 * written in the drawables, and no colour chosen in the settings reaches them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "xhdpi")
class LauncherIconTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun theApplicationDeclaresItsIconsAndItsBanner() {
        val info = context.packageManager.getApplicationInfo(context.packageName, 0)
        assertEquals(R.mipmap.ic_launcher, info.icon)
        assertEquals(R.mipmap.ic_launcher_round, roundIcon(info))
        assertEquals(R.drawable.banner, info.banner)
    }

    @Test
    @Config(sdk = [37])
    fun fromAndroid8TheIconsAreAdaptiveWithASingleColourLayer() {
        listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round).forEach { id ->
            val icon = context.getDrawable(id)
            assertTrue("$icon", icon is AdaptiveIconDrawable)
            assertNotNull((icon as AdaptiveIconDrawable).monochrome)
        }
    }

    @Test
    @Config(sdk = [24, 25])
    fun android7TakesAnImageOf48dp() {
        listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round).forEach { id ->
            val icon = context.getDrawable(id)
            assertTrue("$icon", icon is BitmapDrawable)
            // xhdpi: 2 pixels a dp.
            assertEquals(96, icon!!.intrinsicWidth)
            assertEquals(96, icon.intrinsicHeight)
        }
    }

    @Test
    fun theBannerIs320By180dp() {
        val banner = checkNotNull(context.getDrawable(R.drawable.banner))
        assertEquals(640, banner.intrinsicWidth)
        assertEquals(360, banner.intrinsicHeight)
    }

    @Test
    @Config(sdk = [37])
    fun theSignIsBrassOnNightBlue() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        // The 108 x 108 canvas of the layers, one pixel a unit: the middle of the bar of the T, then the point of the V.
        val foreground = draw(checkNotNull(icon.foreground), 108, 108)
        assertEquals(BRASS, foreground.getPixel(54, 38))
        assertEquals(BRASS, foreground.getPixel(54, 69))
        assertEquals(NIGHT_BLUE, draw(checkNotNull(icon.background), 108, 108).getPixel(2, 2))
        // The themed icon keeps the shape: the system tints it.
        assertEquals(255, android.graphics.Color.alpha(draw(checkNotNull(icon.monochrome), 108, 108).getPixel(54, 38)))
    }

    @Test
    fun theBannerShowsTheBrassSignAndTheNameInOneColour() {
        val banner = draw(checkNotNull(context.getDrawable(R.drawable.banner)), 320, 180)
        assertEquals(BRASS, banner.getPixel(66, 69))
        // The stem of the "l", then that of the "T": one colour from end to end of the name.
        assertEquals(NAME, banner.getPixel(209, 85))
        assertEquals(NAME, banner.getPixel(230, 85))
        assertEquals(NIGHT_BLUE, banner.getPixel(2, 2))
    }

    private fun draw(drawable: Drawable, width: Int, height: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            drawable.setBounds(0, 0, width, height)
            drawable.draw(Canvas(it))
        }

    /** Hidden from the SDK; the system reads it as the launcher does. */
    private fun roundIcon(info: ApplicationInfo): Int = ApplicationInfo::class.java.getField("roundIconRes").getInt(info)

    private companion object {
        const val BRASS = 0xFFD9A441.toInt()
        const val NIGHT_BLUE = 0xFF0B1524.toInt()
        const val NAME = 0xFFEAF0F7.toInt()
    }
}
