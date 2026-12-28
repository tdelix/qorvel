package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow

/** What stands over the bottom of the picture, for the subtitles to keep above it. */
class PictureCover {
    /** Where it begins, in pixels down the window; null while nothing does. */
    var top: Float? by mutableStateOf(null)
        internal set

    /** How much of a picture that ends at [bottom], in pixels down the window, it covers. */
    fun over(bottom: Float): Float = top?.let { bottom - it }?.coerceAtLeast(0f) ?: 0f
}

/** That of the picture shown; nothing covers it by default. */
val LocalPictureCover = staticCompositionLocalOf { PictureCover() }

/** For the controls over the picture: they cover it from here down, as long as they are there. */
@Composable
internal fun Modifier.coversPicture(): Modifier {
    val cover = LocalPictureCover.current
    DisposableEffect(cover) { onDispose { cover.top = null } }
    return onGloballyPositioned { cover.top = it.positionInWindow().y }
}
