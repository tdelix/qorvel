package io.github.zimbrel.qorvel.mobile

import android.view.Surface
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import io.github.zimbrel.qorvel.tv.SubtitleLayer
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.isStill
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.Subtitles
import io.github.zimbrel.qorvel.tv.player.SurfaceRenewal
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.ui.live.LiveHolder
import io.github.zimbrel.qorvel.ui.live.LocalPictureCover
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf

/**
 * The size of the last picture of [live], null before the first. The engine forgets it as it prepares the next channel, while the last picture
 * stays: its size is kept with it. One that rounds to nothing has no proportions to give.
 */
@Composable
internal fun rememberPictureSize(live: LiveHolder<Surface>): State<VideoSize?> = rememberPictureSize(live.engine)

@Composable
internal fun rememberPictureSize(engine: PlaybackEngine<Surface>?): State<VideoSize?> =
    remember(engine) { (engine?.videoSize ?: flowOf(null)).filterNotNull().filter { it.width > 0 && it.height > 0 } }.collectAsState(null)

/**
 * The picture, in its own proportions on black: a surface that [live] hands to its engine when it exists and takes back when it goes.
 * Made once by the live screen, and kept from one channel to the next with the last picture. The screen of the device stays on while it moves, and only then.
 *
 * @param onPlaced told where the picture is in the window, each time it changes.
 */
@Composable
fun VideoSurface(live: LiveHolder<Surface>, modifier: Modifier, onPlaced: (Rect) -> Unit = {}) {
    val session by live.opened.collectAsState()
    val playback = session?.playback?.collectAsState()?.value
    val state = session?.state?.collectAsState()?.value
    val staysOn = state != null && playback != null && !isStill(state, playback)
    val engine = live.engine
    // Between two channels the last picture stays, not what was said over it.
    val said = remember(engine) { SaidBefore() }
    val former = said.asOf(Triple(state?.channel, state?.replay, state?.variant)) { engine?.subtitles?.value }
    PictureSurface(engine, rememberPictureSize(live).value, live::bind, live::unbind, staysOn, modifier, onPlaced, isBlocked = playback is LivePlayback.Blocked, former)
}

/** The subtitles that were there as what plays changed: those of what played before. A screen that comes back to what plays knows of none. */
private class SaidBefore {
    private var played: Any? = null
    private var former: Subtitles? = null

    fun asOf(playing: Any, subtitles: () -> Subtitles?): Subtitles? {
        if (played != null && played != playing) former = subtitles()
        played = playing
        return former
    }
}

/** The same for a movie. */
@Composable
internal fun VideoSurface(movie: MobileMovie, modifier: Modifier, onPlaced: (Rect) -> Unit = {}) {
    val session by movie.opened.collectAsState()
    val staysOn = session?.let { !isStill(it.wanted.collectAsState().value, it.playback.collectAsState().value) } ?: false
    PictureSurface(movie.engine, rememberPictureSize(movie.engine).value, movie::bind, movie::unbind, staysOn, modifier, onPlaced)
}

@Composable
private fun PictureSurface(
    engine: PlaybackEngine<Surface>?,
    size: VideoSize?,
    bind: (owner: Any, Surface) -> Unit,
    unbind: (owner: Any) -> Unit,
    staysOn: Boolean,
    modifier: Modifier,
    onPlaced: (Rect) -> Unit,
    isBlocked: Boolean = false,
    formerSubtitles: Subtitles? = null,
) {
    val place = size?.let { Modifier.aspectRatio(it.width.toFloat() / it.height) } ?: Modifier.fillMaxSize()
    // A surface that a stuck engine may have kept is not given again: the view is made anew, with a surface of its own, as on the TV.
    val renewals by remember(engine) { (engine as? SurfaceRenewal)?.surfaceRenewals ?: MutableStateFlow(0) }.collectAsState()
    val cover = LocalPictureCover.current
    var bottom by remember { mutableFloatStateOf(0f) }
    Box(modifier, contentAlignment = Alignment.Center) {
        key(renewals) {
            val callback = remember {
                object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = bind(this, holder.surface)
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                    override fun surfaceDestroyed(holder: SurfaceHolder) = unbind(this)
                }
            }
            AndroidView(
                factory = { context -> SurfaceView(context).apply { holder.addCallback(callback) } },
                // Where the system draws the picture under the window, the view clears all it may draw on: without a bound, the background and the
                // menu drawn before it went too, on the older versions of Android.
                modifier = place.clipToBounds().onGloballyPositioned { onPlaced(it.boundsInWindow()); bottom = it.positionInWindow().y + it.size.height },
                update = {
                    it.keepScreenOn = staysOn
                    // Its surface goes with the last picture drawn on it, which may be of the programme that is blocked; a new one comes after it.
                    it.visibility = if (isBlocked) View.INVISIBLE else View.VISIBLE
                },
                onRelease = { it.holder.removeCallback(callback); unbind(callback) },
            )
        }
        // In the frame of the picture, above the controls over it; what is blocked is not read either.
        if (engine != null && !isBlocked) SubtitleLayer(engine, raisedBy = with(LocalDensity.current) { cover.over(bottom).toDp() }, place, except = formerSubtitles)
    }
}
