package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.tv.logo.ChannelLogo
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import org.junit.Test

/** The logo of a channel: square, wide, then what stands for it; at the sizes the screens use. */
class ChannelLogoScreenshotTest : ScreenshotTest() {

    @Test
    fun logosAndWhatStandsForThem() {
        val loader = FakeLogoLoader(
            inMemory = mapOf(logo(SQUARE) to bars(120, 120), logo(WIDE) to bars(120, 48)),
        )
        screenshot("channel-logos") {
            AppScreen {
                Column(Modifier.padding(40.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    listOf(22.dp, 32.dp, 60.dp).forEach { size ->
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            ChannelLogo(SQUARE, "Square", 1, loader, size)
                            ChannelLogo(WIDE, "Wide", 2, loader, size)
                            listOf("Arte", "Canal Sport", "FR| TF1 HD", "Mega World Music").forEach { ChannelLogo(null, it, 3, loader, size) }
                            listOf(7, 128, 4021, 12345).forEach { ChannelLogo(null, "***", it, loader, size) }
                        }
                    }
                }
            }
        }
    }

    private fun logo(address: String) = checkNotNull(Logo.of(address))

    /** Drawn at its own size or smaller, without a curve: nothing a machine would draw its own way. */
    private fun bars(width: Int, height: Int) = ImageBitmap(width, height).also { bitmap ->
        val canvas = Canvas(bitmap)
        listOf(Color(0xFF2E86DE), Color.White, Color(0xFFE74C3C)).forEachIndexed { index, colour ->
            val third = width / 3f
            canvas.drawRect(Rect(Offset(third * index, 0f), Size(third, height.toFloat())), Paint().apply { color = colour })
        }
    }

    private companion object {
        const val SQUARE = "http://logos.invalid/square.png"
        const val WIDE = "http://logos.invalid/wide.png"
    }
}
