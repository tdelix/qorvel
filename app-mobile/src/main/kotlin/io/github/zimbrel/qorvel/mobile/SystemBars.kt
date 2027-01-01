package io.github.zimbrel.qorvel.mobile

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Takes the bars of the system away while [hidden], a swipe from an edge showing them for a moment, and gives them back after. */
@Composable
fun SystemBars(hidden: Boolean) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window, hidden) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (hidden) bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
