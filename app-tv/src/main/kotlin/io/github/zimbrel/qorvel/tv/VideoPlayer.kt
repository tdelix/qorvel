package io.github.zimbrel.qorvel.tv

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.SurfaceRenewal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull

/**
 * The picture of [engine], and nothing else: no key, no control, no text. The screen owns the surface and never takes
 * it back between two channels, so the last picture stays, in its own proportions, until the next one draws; unless [hidden].
 * The caller releases [engine], after this leaves.
 *
 * @param keepScreenOn whether the device may not sleep.
 * @param hidden whether the surface is let go, and its last picture with it: shown again, it is a new one, empty until the next picture.
 * @param overPicture what goes with the picture, given its place.
 */
@Composable
fun VideoPlayer(
    engine: PlaybackEngine<Surface>,
    keepScreenOn: Boolean,
    modifier: Modifier = Modifier,
    hidden: Boolean = false,
    overPicture: @Composable (Modifier) -> Unit = {},
) {
    val life = remember(engine) { SurfaceLife() }
    DisposableEffect(life) { onDispose { life.left = true } }

    // The engine forgets the size as soon as it prepares the next channel, while the last picture stays on
    // the surface: its size is kept with it, until the first picture of the next channel brings its own. A size
    // that rounds to nothing (pixels a broken stream makes too narrow) has no proportions to give.
    val pictureSize by remember(engine) { engine.videoSize.filterNotNull().filter { it.width > 0 && it.height > 0 } }.collectAsState(initial = null)
    val pictureModifier = pictureSize
        ?.let { size -> Modifier.aspectRatio(size.width.toFloat() / size.height) }
        ?: Modifier.fillMaxSize()

    // A surface that another engine may have kept is not given again: the view is made anew, with a surface of its own.
    val renewals by remember(engine) { (engine as? SurfaceRenewal)?.surfaceRenewals ?: MutableStateFlow(0) }.collectAsState()
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        key(renewals) {
            AndroidView(
                factory = { context ->
                    SurfaceView(context).apply {
                        // The keys are the screen's.
                        isFocusable = false
                        holder.addCallback(SurfaceCallback(engine, life))
                    }
                },
                update = { view ->
                    view.keepScreenOn = keepScreenOn
                    // Invisible, a surface view destroys its surface: the engine is given none until it shows again.
                    view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
                },
                modifier = pictureModifier,
            )
        }
        overPicture(pictureModifier)
    }
}

/** Whether the player left the screen, and its engine with it: the surface may be destroyed after. */
private class SurfaceLife {
    var left = false
}

/** Hands the surface to the engine while it exists, and takes it back before it is destroyed. */
private class SurfaceCallback(private val engine: PlaybackEngine<Surface>, private val life: SurfaceLife) : SurfaceHolder.Callback {
    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!life.left) engine.setSurface(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!life.left) engine.setSurface(null)
    }
}
