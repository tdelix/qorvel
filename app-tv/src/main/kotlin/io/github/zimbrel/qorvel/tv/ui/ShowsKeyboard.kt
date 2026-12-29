package io.github.zimbrel.qorvel.tv.ui

import android.view.View
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Whether the keyboard of the device is on the screen, over the window of a view. One that floats, or that fills the screen, may not say so. */
internal val LocalShowsKeyboard = staticCompositionLocalOf<(View) -> Boolean> {
    { view -> ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true }
}
