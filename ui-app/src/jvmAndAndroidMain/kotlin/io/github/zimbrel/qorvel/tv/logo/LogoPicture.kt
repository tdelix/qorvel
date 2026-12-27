package io.github.zimbrel.qorvel.tv.logo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap

/** [logo] in a square of [px] pixels, as [loader] has it or once it gives it; null until then, for good when it cannot be had. */
@Composable
fun logoPicture(logo: Logo, loader: LogoLoader, px: Int, beforeAsking: suspend () -> Unit = {}): ImageBitmap? {
    // A row used again for another channel starts without the logo of the last one.
    return key(logo, loader, px) {
        val cached = remember { loader.cached(logo, px) }
        val picture by produceState(cached) { if (value == null) value = loader.load(logo, px, beforeAsking) }
        picture
    }
}
