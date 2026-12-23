package io.github.zimbrel.qorvel.mobile

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** The picture: a surface that [live] hands to its engine when it exists and takes back when it goes. Made once by the live screen. */
@Composable
fun VideoSurface(live: MobileLive, modifier: Modifier) {
    val callback = remember(live) {
        object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = live.bind(holder.surface)
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) = live.bind(null)
        }
    }
    AndroidView(
        factory = { context -> SurfaceView(context).apply { holder.addCallback(callback) } },
        modifier = modifier,
        onRelease = { it.holder.removeCallback(callback); live.bind(null) },
    )
}
