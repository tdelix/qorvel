package io.github.zimbrel.qorvel.mobile

import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.viewinterop.AndroidView
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.isStill
import io.github.zimbrel.qorvel.tv.player.VideoSize
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf

/**
 * The size of the last picture of [live], null before the first. The engine forgets it as it prepares the next channel, while the last picture
 * stays: its size is kept with it. One that rounds to nothing has no proportions to give.
 */
@Composable
internal fun rememberPictureSize(live: MobileLive): State<VideoSize?> =
    remember(live.engine) { (live.engine?.videoSize ?: flowOf(null)).filterNotNull().filter { it.width > 0 && it.height > 0 } }.collectAsState(null)

/**
 * The picture, in its own proportions on black: a surface that [live] hands to its engine when it exists and takes back when it goes.
 * Made once by the live screen, and kept from one channel to the next with the last picture. The screen of the device stays on while it moves, and only then.
 *
 * @param onPlaced told where the picture is in the window, each time it changes.
 */
@Composable
fun VideoSurface(live: MobileLive, modifier: Modifier, onPlaced: (Rect) -> Unit = {}) {
    val callback = remember(live) {
        object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = live.bind(this, holder.surface)
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) = live.unbind(this)
        }
    }
    val size by rememberPictureSize(live)
    val place = size?.let { Modifier.aspectRatio(it.width.toFloat() / it.height) } ?: Modifier.fillMaxSize()
    val session by live.opened.collectAsState()
    val playback = session?.playback?.collectAsState()?.value
    val staysOn = session?.let { !isStill(it.state.collectAsState().value, it.playback.collectAsState().value) } ?: false
    Box(modifier, contentAlignment = Alignment.Center) { AndroidView(
        factory = { context -> SurfaceView(context).apply { holder.addCallback(callback) } },
        // Where the system draws the picture under the window, the view clears all it may draw on: without a bound, the background and the
        // menu drawn before it went too, on the older versions of Android.
        modifier = place.clipToBounds().onGloballyPositioned { onPlaced(it.boundsInWindow()) },
        update = {
            it.keepScreenOn = staysOn
            // Its surface goes with the last picture drawn on it, which may be of the programme that is blocked; a new one comes after it.
            it.visibility = if (playback is LivePlayback.Blocked) View.INVISIBLE else View.VISIBLE
        },
        onRelease = { it.holder.removeCallback(callback); live.unbind(callback) },
    ) }
}
