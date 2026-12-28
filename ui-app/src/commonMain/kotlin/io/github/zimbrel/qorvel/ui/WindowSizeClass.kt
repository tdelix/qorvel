package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

/** How wide a window is: under 600 dp, 600 to 839 dp, 840 dp and over. */
enum class WidthClass { COMPACT, MEDIUM, EXPANDED }

/** A window is short under 480 dp, whatever its width: a phone held sideways. */
enum class HeightClass { SHORT, REGULAR }

data class WindowSizeClass(val width: WidthClass, val height: HeightClass) {
    companion object {
        const val MEDIUM_FROM_DP = 600f
        const val EXPANDED_FROM_DP = 840f
        const val REGULAR_HEIGHT_FROM_DP = 480f

        fun of(widthDp: Float, heightDp: Float) = WindowSizeClass(
            width = when {
                widthDp < MEDIUM_FROM_DP -> WidthClass.COMPACT
                widthDp < EXPANDED_FROM_DP -> WidthClass.MEDIUM
                else -> WidthClass.EXPANDED
            },
            height = if (heightDp < REGULAR_HEIGHT_FROM_DP) HeightClass.SHORT else HeightClass.REGULAR,
        )
    }
}

/** The class of the window the content is in, read in this one place and updated when the window is resized or turned. */
@Composable
fun rememberWindowSizeClass(): WindowSizeClass {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    return remember(size, density) { WindowSizeClass.of(size.width / density, size.height / density) }
}

/** Whether the window is a short one on one of its sides: that of a phone, held upright or sideways. */
@Composable
fun rememberIsPhoneWindow(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    return minOf(size.width, size.height) / density < WindowSizeClass.REGULAR_HEIGHT_FROM_DP
}
