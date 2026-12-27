package io.github.zimbrel.qorvel.tv.logo

import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.ImageBitmap

/** Gives the logos, decoded to fit in a square of `px` pixels, less when the render level sets less. */
@Stable
interface LogoLoader {
    /** [logo] if it is in memory, at once. */
    fun cached(logo: Logo, px: Int): ImageBitmap?

    /**
     * [logo] from the memory, the disk or the network; null when it cannot be had. The network is asked after [beforeAsking] alone:
     * cancelled during it, nothing was asked.
     */
    suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit = {}): ImageBitmap?

    /** Whether [logo] could not be had, and is not to be asked for now. */
    fun isMissing(logo: Logo): Boolean = false
}
